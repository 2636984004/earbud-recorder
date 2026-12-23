package org.local.btrecord;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import android.os.PersistableBundle;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.tasks.Tasks;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class DriveBackupJob extends JobService {
  private static final String CLIP="clip", REMOVE="remove";
  private static final int BASE=1600000;
  private static final ExecutorService EXEC=Executors.newSingleThreadExecutor();
  private final Map<JobParameters,Future<?>> active=new HashMap<>();

  static void schedule(Context c,String clip){schedule(c,clip,false);}
  static void scheduleRemoval(Context c,String clip){schedule(c,clip,true);}
  private static synchronized void schedule(Context c,String clip,boolean removal) {
    JobScheduler scheduler=c.getSystemService(JobScheduler.class);
    for(JobInfo j:scheduler.getAllPendingJobs())if(j.getService().getClassName().equals(DriveBackupJob.class.getName())
      &&clip.equals(j.getExtras().getString(CLIP))&&j.getExtras().getBoolean(REMOVE)==removal)return;
    android.content.SharedPreferences state=DriveAuth.settings(c);
    // The counter is app-private and never reset by disconnect or reauthorization.
    int id=state.getInt("next_job",BASE);
    if(id==Integer.MAX_VALUE||!state.edit().putInt("next_job",id+1).commit()){report(c,clip,removal,removal?"云盘删除任务未启动":"备份任务未启动");return;}
    PersistableBundle data=new PersistableBundle();data.putString(CLIP,clip);data.putBoolean(REMOVE,removal);
    JobInfo job=new JobInfo.Builder(id,new ComponentName(c,DriveBackupJob.class))
      .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
      .setBackoffCriteria(30000L,JobInfo.BACKOFF_POLICY_EXPONENTIAL).setExtras(data).build();
    if(scheduler.schedule(job)!=JobScheduler.RESULT_SUCCESS)report(c,clip,removal,removal?"云盘删除任务未启动":"备份任务未启动");
  }
  static void resumePending(Context c,String account) throws IOException {
    for(BackupQueue.Entry e:BackupCommit.queue(c).pending(account))schedule(c,e.clip);
    resumeRemovals(c,account);
  }
  static void resumeRemovals(Context c,String account)throws IOException {
    if(account==null||account.isEmpty())return;
    BackupQueue queue=BackupCommit.queue(c);
    for(BackupQueue.Entry e:queue.removals(account)){
      if("prepared".equals(e.deletion))queue.recoverRemoval(e,localMissing(c,e));
      BackupQueue.Entry next=queue.read(e.clip);
      if(next!=null&&"queued".equals(next.deletion))scheduleRemoval(c,e.clip);
    }
  }
  private static boolean localMissing(Context c,BackupQueue.Entry e){
    try{
      Uri u=Uri.parse(e.source);
      if("content".equals(u.getScheme())&&"media".equals(u.getAuthority())){
        try(android.database.Cursor row=c.getContentResolver().query(u,new String[]{"_display_name"},null,null,null)){
          return row!=null&&!row.moveToFirst();
        }
      }
      if("file".equals(u.getScheme())){
        File f=new File(u.getPath()).getCanonicalFile();
        return f.getParentFile().equals(c.getFilesDir().getCanonicalFile())&&f.getName().equals(e.clip)
          &&java.nio.file.Files.notExists(f.toPath());
      }
    }catch(IOException|RuntimeException ignored){/* Uncertain is not missing. */}
    return false;
  }
  static void cancel(Context c){
    JobScheduler scheduler=c.getSystemService(JobScheduler.class);
    for(JobInfo j:scheduler.getAllPendingJobs())if(j.getService().getClassName().equals(DriveBackupJob.class.getName()))scheduler.cancel(j.getId());
  }
  static void problem(Context c,String clip,String message){
    DriveAuth.settings(c).edit().putString("problem",message).putString("clip_error:"+clip,message).apply();
  }
  private static void report(Context c,String clip,boolean removal,String message){
    if(removal)DriveAuth.settings(c).edit().putString("delete_error:"+clip,message).apply();
    else problem(c,clip,message);
  }
  @Override public boolean onStartJob(JobParameters params) {
    if(!DriveAuth.enabled(this))return false;
    active.put(params,EXEC.submit(()->{
      final boolean retry=runJob(params);
      getMainExecutor().execute(()->{if(active.remove(params)!=null)jobFinished(params,retry);});
    }));
    return true;
  }
  @Override public boolean onStopJob(JobParameters params){
    Future<?> f=active.remove(params);if(f!=null)f.cancel(true);return DriveAuth.enabled(this);
  }
  private boolean runJob(JobParameters params){
    String clip=params.getExtras().getString(CLIP);
    boolean removal=params.getExtras().getBoolean(REMOVE);
    if(clip==null)return false;
    try {
      BackupQueue q=BackupCommit.queue(this);BackupQueue.Entry e=q.read(clip);
      if(e==null||!DriveAuth.permits(this,e.account))return false;
      if(removal?!"queued".equals(e.deletion):e.verified||!e.deletion.isEmpty())return false;
      String email=DriveAuth.settings(this).getString(DriveAuth.EMAIL,null);
      if(email==null){report(this,clip,removal,"请重新连接 Google 云盘");return false;}
      com.google.android.gms.auth.api.identity.AuthorizationResult r=Tasks.await(
        Identity.getAuthorizationClient(this).authorize(DriveAuth.request(email)),25,TimeUnit.SECONDS);
      if(r.hasResolution()||r.getAccessToken()==null){report(this,clip,removal,"请重新连接 Google 云盘");return false;}
      String token=r.getAccessToken();String actual=DriveTransport.owner(token)[0];
      if(!e.account.equals(actual)){report(this,clip,removal,"云盘账号不符，任务已暂停");return false;}
      if(removal){
        if(!DriveAuth.permits(this,e.account))return false;
        TrashRunner.run(q,e.account,clip,a->DriveAuth.permits(this,a),
          (entry,consent)->DriveTransport.trashRecording(token,entry,consent));
        if("done".equals(q.read(clip).deletion))DriveAuth.settings(this).edit()
          .remove("delete_error:"+clip).remove("clip_error:"+clip).apply();
        return false;
      }
      BackupRunner.run(q,e.account,clip,this::openSource,new DriveBackupRemote(actual,token,null),a->DriveAuth.permits(this,a));
      if(q.read(clip).verified)DriveAuth.settings(this).edit().remove("problem").remove("clip_error:"+clip).apply();
      return false;
    } catch(DriveTransport.ApiError e) {
      if(e.needsAuthorization()){report(this,clip,removal,"请重新连接 Google 云盘");return false;}
      if(removal){
        boolean retry=e.isTransient();
        // A missing/inaccessible file is not successful deletion. Bound the eventual-consistency retries.
        if(e.code==404){
          android.content.SharedPreferences prefs=DriveAuth.settings(this);
          int tries=prefs.getInt("delete_missing:"+clip,0);
          prefs.edit().putInt("delete_missing:"+clip,tries+1).apply();
          retry=tries<2;
        }
        report(this,clip,true,retry?"云盘待删除，系统会重试":"云盘文件或权限无法核实，未确认删除");
        return retry;
      }
      problem(this,clip,e.isTransient()?"上传暂未完成，系统会重试":"云盘拒绝或校验未通过");
      return e.isTransient();
    } catch(FileNotFoundException e){problem(this,clip,"原录音不存在，未上传");return false;}
    catch(InterruptedException e){Thread.currentThread().interrupt();return true;}
    catch(TimeoutException|IOException e){report(this,clip,removal,removal?"云盘待删除，系统会重试":"上传暂未完成，系统会重试");return true;}
    catch(ExecutionException|RuntimeException e){report(this,clip,removal,"Google 授权暂不可用，请重新连接");return false;}
  }
  private InputStream openSource(BackupQueue.Entry e)throws IOException {
    Uri u=Uri.parse(e.source);
    if("content".equals(u.getScheme())&&"media".equals(u.getAuthority())){
      InputStream in=getContentResolver().openInputStream(u);if(in==null)throw new FileNotFoundException();return in;
    }
    if("file".equals(u.getScheme())){
      File f=new File(u.getPath()).getCanonicalFile();
      if(f.getParentFile().equals(getFilesDir().getCanonicalFile())&&f.getName().equals(e.clip))return new FileInputStream(f);
    }
    throw new FileNotFoundException("Unknown recording location");
  }
}

