package org.local.btrecord;
import android.media.AudioRecord;
import android.media.AudioFormat;
import android.media.MediaRecorder;
import android.os.SystemClock;
import java.io.*;
final class FlacCapture {
  private volatile boolean running=true,failed;
  private long captured;
  private final AudioRecord mic;
  private final Flac flac;
  private final Thread worker;
  private final int rate;
  FlacCapture(File file)throws IOException{
    AudioRecord input=null;int selected=0;
    for(int hz:new int[]{48000,44100,16000}){
      int n=AudioRecord.getMinBufferSize(hz,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
      if(n<=0)continue;
      try{
        input=new AudioRecord(MediaRecorder.AudioSource.MIC,hz,AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,Math.max(n*2,8192));
        if(input.getState()==AudioRecord.STATE_INITIALIZED){selected=hz;break;}
      }catch(IllegalArgumentException ignored){}
      if(input!=null){input.release();input=null;}
    }
    if(input==null)throw new IOException("microphone unavailable");
    mic=input;rate=selected;
    Flac f=null;
    try{
      f=new Flac(file,rate);mic.startRecording();
      if(mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("microphone did not start");
    }catch(Exception e){
      try{mic.release();}catch(RuntimeException ignored){}
      if(f!=null)try{f.close();}catch(IOException ignored){}
      throw new IOException(e);
    }
    flac=f;worker=new Thread(this::capture,"FLAC capture");worker.start();
  }
  private void capture(){
    short[] b=new short[2048];
    try{
      while(true){
        boolean live=running;
        int n=mic.read(b,0,b.length,AudioRecord.READ_NON_BLOCKING);
        if(n<0)throw new IOException("microphone read "+n);
        if(n>0){flac.append(b,n);captured+=n;}
        if(!live)break;
        if(n==0)SystemClock.sleep(10);
      }
    }catch(Exception e){failed=true;}
    finally{
      try{flac.close();}catch(IOException e){failed=true;}
      try{mic.stop();}catch(RuntimeException ignored){}
      mic.release();
    }
  }
  boolean stop(){
    running=false;
    try{worker.join(2000);}catch(InterruptedException e){Thread.currentThread().interrupt();return false;}
    return !worker.isAlive()&&!failed&&captured>=rate*3L/10;
  }
}
