package org.local.btrecord;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
  private static final String HOME="https://appassets.androidplatform.net/";
  private WebView web;
  private WebMessagePort channel;
  private final Handler handler=new Handler(Looper.getMainLooper());
  private final ExecutorService catalog=Executors.newSingleThreadExecutor();
  private final ExecutorService audio=Executors.newSingleThreadExecutor();
  private final Map<String,RecordStore.Clip> records=new HashMap<>();
  private final Map<String,Long> lengths=new HashMap<>();
  private final Map<String,String> ids=new HashMap<>();
  private final Map<String,Long> cachedTimes=new HashMap<>();
  private SharedPreferences ui;
  private boolean visible,ready,prepared,cutting;
  private int revision=-1,generation,sequence;
  private long end,scanAt;
  private String lastLibrary="",lastState="",lastNote="";
  private MediaPlayer player;
  private Future<?> analysis;

  private static JSONObject packet(String type,Object... pairs){
    try{
      JSONObject v=new JSONObject().put("type",type);
      for(int i=0;i<pairs.length;i+=2)v.put((String)pairs[i],pairs[i+1]);
      return v;
    }catch(JSONException ex){throw new IllegalArgumentException(ex);}
  }
  private void send(JSONObject data){
    if(ready&&channel!=null&&!isDestroyed())channel.postMessage(new WebMessage(data.toString()));
  }
  private void toast(String s){
    if(ready)send(packet("notice","text",s));else Toast.makeText(this,s,Toast.LENGTH_SHORT).show();
  }
  @Override public void onCreate(Bundle state){
    super.onCreate(state);
    ui=getSharedPreferences("flower",MODE_PRIVATE);
    web=new WebView(this);
    web.setBackgroundColor(0xfffffefa);
    getWindow().setStatusBarColor(0xffeee3fe);getWindow().setNavigationBarColor(0xfffffefa);
    getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    android.widget.FrameLayout root=new android.widget.FrameLayout(this);
    if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,i)->{
      android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
      v.setPadding(b.left,b.top,b.right,b.bottom);return i;
    });
    root.addView(web);setContentView(root);
    WebSettings ws=web.getSettings();
    ws.setAllowFileAccess(false);ws.setAllowContentAccess(false);ws.setBlockNetworkLoads(true);
    ws.setJavaScriptEnabled(true);ws.setSupportMultipleWindows(false);
    web.setWebViewClient(new WebViewClient(){
      @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
      @Override public void onPageFinished(WebView w,String url){
        if(!HOME.equals(url)||channel!=null)return;
        WebMessagePort[] pair=w.createWebMessageChannel();channel=pair[0];
        channel.setWebMessageCallback(new WebMessagePort.WebMessageCallback(){
          @Override public void onMessage(WebMessagePort p,WebMessage m){
            if(p!=channel||isDestroyed())return;
            try{command(new JSONObject(m.getData()));}catch(Exception ex){toast("操作未完成，请重试");}
          }
        },handler);
        w.postWebMessage(new WebMessage("flower",new WebMessagePort[]{pair[1]}),Uri.parse(HOME));
      }
    });
    try(InputStream in=getAssets().open("flower.html");ByteArrayOutputStream out=new ByteArrayOutputStream()){
      RecordStore.transfer(in,out);
      web.loadDataWithBaseURL(HOME,out.toString("UTF-8"),"text/html","UTF-8",null);
    }catch(IOException e){toast("无法加载本地界面");finish();}
  }
  @Override public void onBackPressed(){
    if(ready)send(packet("back"));else super.onBackPressed();
  }
  private SessionFace face(){
    return SessionFace.of(RecorderService.active!=null,RecorderService.recording,RecorderService.saving);
  }
  private void render(){
    if(!ready)return;
    SessionFace f=face();
    if(f==SessionFace.LIVE&&player!=null)release();
    Uri folder=LocalCopy.folder(this);
    String note=RecorderService.feedback,copy=LocalCopy.latest;
    if(note.equals(SessionFace.OFF.title)||note.equals(SessionFace.READY.title)||f==SessionFace.LIVE||f==SessionFace.SAVING)note="";
    if(!copy.isEmpty()&&f!=SessionFace.LIVE&&f!=SessionFace.SAVING)note+=(note.isEmpty()?"":"\n")+copy;
    JSONObject data=packet("state","mode",f.name(),"title",f.title,"hint",f.hint,
      "enabled",DriveAuth.enabled(this),"problem",DriveAuth.settings(this).getString("problem",""),
      "motion",android.animation.ValueAnimator.areAnimatorsEnabled(),"animate",ui.getBoolean("animate",true),
      "folder",folder==null?"":LocalCopy.label(folder),"elapsed",RecorderService.elapsedRecordingMillis()/250*250);
    if(!data.toString().equals(lastState)||!note.equals(lastNote)){
      lastState=data.toString();
      if(!note.equals(lastNote))try{data.put("note",note);}catch(JSONException ignored){}
      lastNote=note;send(data);
    }
  }
  private final Runnable tick=new Runnable(){public void run(){
    if(!visible)return;
    render();
    if(ready&&(revision!=RecorderService.savedRevision||SystemClock.elapsedRealtime()>scanAt))refresh();
    if(player!=null&&prepared){
      try{
        int ms=player.getCurrentPosition();
        if(ms>=end)finishPlay();else send(packet("progress","seq",sequence,"active",true,"ms",ms));
      }catch(RuntimeException ex){finishPlay();}
    }
    handler.postDelayed(this,player!=null?75:240);
  }};
  private void refresh(){
    if(!ready||isDestroyed())return;
    int gen=++generation;revision=RecorderService.savedRevision;scanAt=Long.MAX_VALUE;
    catalog.execute(()->{
      try{
        JSONArray data=new JSONArray();
        BackupQueue opened=null;
        List<BackupQueue.Entry> removals=Collections.emptyList();
        try{opened=BackupCommit.queue(this);removals=opened.removals(null);}catch(IOException|RuntimeException ignored){}
        BackupQueue queue=opened;
        int pendingDeletes=0,localUncertain=0;
        String deleteError="";
        for(BackupQueue.Entry item:removals){
          if("prepared".equals(item.deletion)){localUncertain++;continue;}
          pendingDeletes++;
          String issue=DriveAuth.settings(this).getString("delete_error:"+item.clip,"");
          if(!issue.isEmpty())deleteError=issue;
        }
        String removalNote=pendingDeletes==0?"":pendingDeletes+" 条云盘待删除"+
          (!DriveAuth.enabled(this)?" · 请先连接原来的 Google 云盘":deleteError.isEmpty()?"": " · "+deleteError);
        if(localUncertain>0)removalNote+=(removalNote.isEmpty()?"":"；")+localUncertain+" 条未核实本机删除，请检查录音列表";
        Map<String,RecordStore.Clip> fresh=new HashMap<>();Map<String,Long> durations=new HashMap<>();
        SimpleDateFormat day=new SimpleDateFormat("yyyy-MM-dd",Locale.ROOT),clock=new SimpleDateFormat("HH:mm",Locale.ROOT);
        for(RecordStore.Clip c:RecordStore.list(this)){
          if(Thread.currentThread().isInterrupted())return;
          String key=ids.computeIfAbsent(c.name,n->UUID.randomUUID().toString());
          long duration=cachedTimes.computeIfAbsent(c.name,n->RecordStore.duration(this,c));
          if(duration<=0)cachedTimes.remove(c.name);
          fresh.put(key,c);durations.put(key,duration);
          int sync=LibraryStatus.UNKNOWN;
          String failure=DriveAuth.settings(this).getString("clip_error:"+c.name,"");
          try{
            BackupQueue.Entry entry=queue==null?null:queue.read(c.name);
            sync=LibraryStatus.of(entry,entry!=null&&DriveAuth.permits(this,entry.account),!failure.isEmpty());
          }catch(Exception ignored){}
          Date date=new Date(c.time);String hour=clock.format(date);
          String title=ui.getString("name:"+c.name,LibraryStatus.title(hour));
          data.put(packet("clip","key",key,"name",title,"date",day.format(date),"clock",hour,
            "dur",Math.max(duration,0)/1000d,"share",c.uri!=null,"sync",sync,"failure",failure,"fav",ui.getBoolean("fav:"+c.name,false)));
        }
        JSONObject result=packet("library","items",data,"removalNote",removalNote);String serial=result.toString();
        handler.post(()->{
          if(isDestroyed()||generation!=gen)return;
          records.clear();records.putAll(fresh);lengths.clear();lengths.putAll(durations);
          if(!lastLibrary.equals(serial)){lastLibrary=serial;send(result);}
          scanAt=SystemClock.elapsedRealtime()+(DriveAuth.enabled(this)?10000:60000);
        });
      }catch(Exception ex){handler.post(()->{if(gen==generation&&!isDestroyed()){scanAt=SystemClock.elapsedRealtime()+15000;toast("无法读取录音列表");}});}
    });
  }
  private void command(JSONObject m)throws Exception{
    String a=m.getString("a");
    if(a.equals("ready")){ready=true;render();refresh();return;}
    if(!visible||!ready)return;
    RecorderService r=RecorderService.active;
    switch(a){
      case "exit":super.onBackPressed();return;
      case "arm":arm();return;
      case "toggle":
        if(r!=null&&face().name().equals(m.optString("expected"))&&!RecorderService.saving){
          release();r.toggleManual();render();
        }return;
      case "pauseArm":
        if(face()==SessionFace.READY){
          getSharedPreferences("settings",0).edit().putBoolean("armedByOwner",false).apply();
          stopService(new Intent(this,RecorderService.class));
        }return;
      case "tone":if(r!=null&&face()==SessionFace.READY){release();r.claimWithTone(true);}return;
      case "motion":
        if(!android.animation.ValueAnimator.areAnimatorsEnabled()){toast("系统动画已关闭");return;}
        ui.edit().putBoolean("animate",!ui.getBoolean("animate",true)).apply();render();return;
      case "connect":DriveAuth.connect(this);return;
      case "disconnect":DriveAuth.disable(this);render();refresh();return;
      case "folder":
        Intent d=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        d.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        startActivityForResult(d,42);return;
      case "unfolder":LocalCopy.disable(this);render();return;
      case "stop":release();return;
    }
    String key=m.getString("key");RecordStore.Clip c=records.get(key);
    if(c==null){toast("录音已变更，请重新选择");refresh();return;}
    long duration=lengths.get(key);
    switch(a){
      case "star":ui.edit().putBoolean("fav:"+c.name,m.getBoolean("fav")).apply();refresh();break;
      case "rename":
        String name=m.getString("name").trim();
        if(name.isEmpty()||name.codePointCount(0,name.length())>6)throw new IllegalArgumentException();
        ui.edit().putString("name:"+c.name,name).apply();refresh();break;
      case "share":if(c.uri!=null)share(c);break;
      case "copyFile":if(LocalCopy.folder(this)!=null){LocalCopy.enqueue(this,c.uri,c.file,c.name);toast("正在另存");}break;
      case "remove":
        release();
        catalog.execute(()->{
          String note;
          try{
            String source=c.uri!=null?c.uri.toString():c.file.toURI().toString();
            BackupQueue.RemoveResult result=BackupCommit.queue(this).remove(c.name,source,()->
              c.uri!=null?getContentResolver().delete(c.uri,null,null)==1:c.file.delete());
            if(result!=BackupQueue.RemoveResult.FAILED)ui.edit().remove("name:"+c.name).remove("fav:"+c.name).apply();
            if(result==BackupQueue.RemoveResult.CLOUD_PENDING&&DriveAuth.enabled(this))
              DriveBackupJob.scheduleRemoval(this,c.name);
            note=result==BackupQueue.RemoveResult.CLOUD_PENDING?"本机已删除，云盘待删除":
              result==BackupQueue.RemoveResult.LOCAL_ONLY?"本机已删除":"未删除";
          }catch(IOException|RuntimeException ex){note="删除未核实，请检查录音列表";}
          final String message=note;
          handler.post(()->{if(!isDestroyed()){toast(message);refresh();}});
        });break;
      case "peaks":
        if(analysis!=null)analysis.cancel(true);
        if(duration>0)analysis=audio.submit(()->{
          try{
            int[] peaks=PcmEdit.decode(this,c,0,duration,null);
            JSONArray values=new JSONArray();for(int p:peaks)values.put(Math.sqrt(p/32768d));
            handler.post(()->send(packet("peaks","key",key,"values",values)));
          }catch(Exception ignored){/* The time slider remains usable without a waveform. */}
        });break;
      case "play":case "trim":
        long start=m.getLong("start"),until=m.getLong("end");
        if(start<0||until<=start||until>duration||RecorderService.recording){toast("请检查选段或结束录音");return;}
        if(a.equals("play"))play(c,start,until,m.getInt("seq"));
        else trim(c,start,until);
        break;
    }
  }
  private void trim(RecordStore.Clip c,long from,long to){
    if(cutting||to-from<490){toast("请等待剪辑完成或选择更长的片段");return;}
    if(analysis!=null)analysis.cancel(true);
    cutting=true;
    Context app=getApplicationContext();
    audio.execute(()->{
      File temp=null;
      try{
        temp=File.createTempFile("selection-",".part",app.getCacheDir());
        PcmEdit.decode(app,c,from,to,temp);
        String saved=RecordStore.saveSelection(app,temp);
        handler.post(()->{if(!isDestroyed()){send(packet("saved","text","选段"+saved));refresh();}});
      }catch(Exception e){handler.post(()->{if(!isDestroyed())toast("选段另存失败，原件未改动");});}
      finally{if(temp!=null&&temp.exists())temp.delete();handler.post(()->cutting=false);}
    });
  }
  private void play(RecordStore.Clip c,long from,long to,int seq){
    release();sequence=seq;end=to;
    try{
      MediaPlayer p=player=new MediaPlayer();
      if(c.uri!=null)p.setDataSource(this,c.uri);else p.setDataSource(c.file.getAbsolutePath());
      p.setOnErrorListener((mp,w,e)->{if(mp==player){finishPlay();toast("无法播放");}return true;});
      p.setOnCompletionListener(mp->{if(mp==player)finishPlay();});
      p.setOnSeekCompleteListener(mp->{if(mp==player)begin(mp);});
      p.setOnPreparedListener(mp->{if(mp!=player)return;if(from>0)mp.seekTo(from,MediaPlayer.SEEK_CLOSEST);else begin(mp);});
      p.prepareAsync();
    }catch(Exception ex){finishPlay();toast("无法播放");}
  }
  private void begin(MediaPlayer p){
    if(RecorderService.recording||!visible){finishPlay();return;}
    try{p.start();prepared=true;}catch(RuntimeException e){finishPlay();}
  }
  private void finishPlay(){release();send(packet("progress","seq",sequence,"ms",0,"active",false));}
  private void release(){
    prepared=false;
    if(player!=null){player.release();player=null;}
  }
  private void share(RecordStore.Clip c){
    Intent s=new Intent(Intent.ACTION_SEND).setType(RecordStore.mime(c.name)).putExtra(Intent.EXTRA_STREAM,c.uri);
    s.setClipData(ClipData.newRawUri("录音",c.uri));s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    try{startActivity(Intent.createChooser(s,"分享录音"));}catch(RuntimeException e){toast("无法分享");}
  }
  @Override protected void onActivityResult(int q,int a,Intent i){
    super.onActivityResult(q,a,i);if(q==DriveAuth.REQUEST){DriveAuth.result(this,a,i);return;}if(q==42&&a==RESULT_OK&&i!=null){
      try{LocalCopy.configure(this,i.getData(),i.getFlags());refresh();}
      catch(RuntimeException e){toast("未取得权限，请选择手机内的专用文件夹");}
    }
  }
  private boolean allowed(){
    return checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED &&
      (Build.VERSION.SDK_INT<33||checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED);
  }
  private void arm(){
    if(RecorderService.active!=null)return;
    if(!allowed()){requestPermissions(Build.VERSION.SDK_INT>=33?new String[]{Manifest.permission.RECORD_AUDIO,Manifest.permission.POST_NOTIFICATIONS}:new String[]{Manifest.permission.RECORD_AUDIO},43);return;}
    try{startForegroundService(new Intent(this,RecorderService.class));}
    catch(RuntimeException e){toast("无法开启待命");}
  }
  @Override public void onRequestPermissionsResult(int q,String[] p,int[] g){
    super.onRequestPermissionsResult(q,p,g);if(q==43&&allowed())arm();
  }
  @Override public boolean dispatchKeyEvent(KeyEvent k){
    RecorderService s=RecorderService.active;
    if(s!=null&&RecorderService.isMediaKey(k.getKeyCode())){
      if(k.getAction()==KeyEvent.ACTION_DOWN&&k.getRepeatCount()==0){release();s.mediaPress();}return true;
    }return super.dispatchKeyEvent(k);
  }
  @Override protected void onStart(){
    super.onStart();web.onResume();visible=true;lastState="";refresh();tick.run();
    if(DriveAuth.enabled(this))catalog.execute(()->{
      try{DriveBackupJob.resumeRemovals(this,DriveAuth.settings(this).getString(BackupCommit.ACCOUNT,null));}
      catch(IOException|RuntimeException ignored){/* The cloud sheet reports unresolved records. */}
    });
    if(getSharedPreferences("settings",0).getBoolean("armedByOwner",false)&&allowed()){
      getSystemService(NotificationManager.class).cancel(BootReminder.ID);arm();
    }
  }
  @Override protected void onStop(){
    visible=false;handler.removeCallbacks(tick);if(player!=null)finishPlay();web.onPause();super.onStop();
  }
  @Override protected void onDestroy(){
    handler.removeCallbacks(tick);ready=false;
    if(channel!=null){channel.close();channel=null;}
    if(analysis!=null)analysis.cancel(true);
    catalog.shutdownNow();audio.shutdown();release();web.destroy();super.onDestroy();
  }
}




