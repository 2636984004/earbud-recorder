package org.local.btrecord;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import android.view.KeyEvent;
import java.io.File;
import java.util.UUID;

public final class RecorderService extends Service {
  private static final String WAIT_CHANNEL="earbud_next_standby";
  static final String RECORDING_CHANNEL="earbud_next_recording";
  private static final String STOP="org.local.btrecord.next.STOP";
  static RecorderService active;
  static boolean recording;
  static boolean saving;
  static int savedRevision;
  static String feedback="耳机未待命";
  private final Handler main=new Handler(Looper.getMainLooper());
  private MediaSession session;
  private AudioTrack cue;
  private FlacCapture recorder;
  private File current;
  private long started,lastPress=-1000;
  private String captureId;
  static long elapsedRecordingMillis(){
    return active==null||!recording?0:Math.max(0,SystemClock.elapsedRealtime()-active.started);
  }
  @Override public IBinder onBind(Intent i){return null;}
  @Override public int onStartCommand(Intent i,int flags,int id){
    if(i!=null&&STOP.equals(i.getAction())){
      if(recording&&captureId!=null&&captureId.equals(i.getStringExtra("id")))finish();
      if(session==null)stopSelf(id);
      return START_NOT_STICKY;
    }
    if(session!=null)return START_NOT_STICKY;
    NotificationManager n=getSystemService(NotificationManager.class);
    n.createNotificationChannel(new NotificationChannel(WAIT_CHANNEL,"待命",NotificationManager.IMPORTANCE_LOW));
    NotificationChannel cap=new NotificationChannel(RECORDING_CHANNEL,"正在录音",NotificationManager.IMPORTANCE_DEFAULT);
    cap.setSound(null,null);cap.enableVibration(false);n.createNotificationChannel(cap);
    try{startForeground(41,notification(false,"耳机已待命"));}
    catch(RuntimeException e){feedback="无法开启待命，请检查权限";stopSelf(id);return START_NOT_STICKY;}
    active=this;
    getSharedPreferences("settings",0).edit().putBoolean("armedByOwner",true).apply();
    session=new MediaSession(this,"EarbudRecorderNext");
    session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS|MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
    session.setCallback(new MediaSession.Callback(){
      @Override public boolean onMediaButtonEvent(Intent i){
        KeyEvent k=i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if(k==null||!isMediaKey(k.getKeyCode()))return false;
        if(k.getAction()==KeyEvent.ACTION_DOWN&&k.getRepeatCount()==0)mediaPress();
        return true;
      }
      @Override public void onPlay(){mediaPress();}
      @Override public void onPause(){mediaPress();}
      @Override public void onStop(){if(recording)finish();}
    },main);
    session.setActive(true);claimWithTone(false);
    return START_NOT_STICKY;
  }
  static boolean isMediaKey(int k){
    return k==KeyEvent.KEYCODE_HEADSETHOOK||k==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||
      k==KeyEvent.KEYCODE_MEDIA_PLAY||k==KeyEvent.KEYCODE_MEDIA_PAUSE;
  }
  void mediaPress(){long t=SystemClock.elapsedRealtime();if(t-lastPress>=300){lastPress=t;toggleManual();}}
  void toggleManual(){if(saving)return;if(recording)finish();else begin();}
  private Notification notification(boolean capture,String text){
    PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b=new Notification.Builder(this,capture?RECORDING_CHANNEL:WAIT_CHANNEL)
      .setSmallIcon(org.local.btrecord.next.R.drawable.ic_stat_flower).setContentTitle(capture?"正在录音":"耳机录音")
      .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open);
    if(capture&&captureId!=null){
      Intent stop=new Intent(this,RecorderService.class).setAction(STOP)
        .setData(Uri.parse("earbud-next:stop/"+captureId)).putExtra("id",captureId);
      b.addAction(new Notification.Action.Builder(null,"停止并保存",
        PendingIntent.getService(this,2,stop,PendingIntent.FLAG_IMMUTABLE)).build());
      b.setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis()-elapsedRecordingMillis());
    }
    return b.build();
  }
  private void route(boolean playing){
    if(session!=null)session.setPlaybackState(new PlaybackState.Builder()
      .setActions(PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_STOP)
      .setState(playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,0,playing?1f:0f).build());
  }
  private void publish(String s){
    feedback=s;route(recording);
    if(active!=this)return;
    NotificationManager n=getSystemService(NotificationManager.class);
    n.notify(41,notification(false,recording?"服务已开启":s));
    if(recording)n.notify(43,notification(true,"再短按一次耳机可停止"));
    else n.cancel(43);
  }
  private void closeCue(){if(cue!=null){try{cue.release();}catch(RuntimeException ignored){}cue=null;}}
  void claimWithTone(boolean audible){
    if(recording||saving)return;closeCue();
    try{
      short[] samples=new short[7200];
      for(int i=0;i<samples.length;i++){
        double edge=Math.min(1,Math.min(i,samples.length-1-i)/440.0);
        samples[i]=(short)(2200*edge*Math.sin(2*Math.PI*520*i/24000.0));
      }
      AudioTrack t=new AudioTrack.Builder()
        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(new AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.length*2).build();
      cue=t;
      if(t.write(samples,0,samples.length)!=samples.length)throw new IllegalStateException();
      route(true);t.setVolume(audible?1f:0f);t.play();
      main.postDelayed(()->{if(cue==t){closeCue();publish("耳机已待命");}},650);
    }catch(RuntimeException e){closeCue();publish("未能播放提示音；请确认耳机按键");}
  }
  private void begin(){
    closeCue();NotificationManager n=getSystemService(NotificationManager.class);
    NotificationChannel channel=n.getNotificationChannel(RECORDING_CHANNEL);
    if(!n.areNotificationsEnabled()||channel==null||channel.getImportance()==NotificationManager.IMPORTANCE_NONE){publish("先开启「正在录音」通知");return;}
    captureId=UUID.randomUUID().toString();current=new File(getFilesDir(),"partial-"+captureId+".flac");
    try{recorder=new FlacCapture(current);started=SystemClock.elapsedRealtime();recording=true;publish("正在录音");}
    catch(Exception e){current.delete();captureId=null;publish("录音没开始，请检查麦克风");}
  }
  private void finish(){
    if(!recording||recorder==null)return;
    final FlacCapture capture=recorder;final File f=current;final Context app=getApplicationContext();
    recorder=null;current=null;recording=false;captureId=null;saving=true;publish("正在保存…");
    new Thread(()->{
      String msg="未保存：录音过短或输入失败";boolean done=false;
      if(capture.stop()){
        try{msg=RecordStore.save(app,f);done=true;}
        catch(Exception e){msg="保存失败，暂存文件仍保留";}
      }
      final String result=msg;final boolean saved=done;
      main.post(()->{saving=false;if(saved)savedRevision++;publish(result);});
    },"finish-flac").start();
  }
  @Override public void onDestroy(){
    main.removeCallbacksAndMessages(null);closeCue();
    active=null;if(recording)finish();
    if(session!=null){session.setActive(false);session.release();session=null;}
    getSystemService(NotificationManager.class).cancel(43);
    stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
  }
}

