package org.local.btrecord;

import android.content.Context;
import android.media.*;
import java.io.*;
import java.nio.*;

/** Only the recorder's mono 16-bit FLAC is accepted. Never writes to the source. */
final class PcmEdit {
  static int[] decode(Context context,RecordStore.Clip clip,long from,long to,File dest)throws IOException{
    MediaExtractor ex=new MediaExtractor();
    MediaCodec dec=null;
    try{
      if(clip.uri!=null)ex.setDataSource(context,clip.uri,null);else ex.setDataSource(clip.file.getAbsolutePath());
      if(ex.getTrackCount()<1)throw new IOException("no audio");
      MediaFormat format=ex.getTrackFormat(0);
      int rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
      if(!"audio/flac".equals(format.getString(MediaFormat.KEY_MIME))||format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=1)
        throw new IOException("unsupported recording");
      SampleRange range=new SampleRange(from,to,rate);
      ex.selectTrack(0);
      if(from>0)ex.seekTo(from*1000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
      format.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
      dec=MediaCodec.createDecoderByType("audio/flac");
      dec.configure(format,null,null,0);dec.start();
      try(Flac out=dest==null?null:new Flac(dest,rate)){
        return pump(ex,dec,range,out);
      }
    }finally{
      if(dec!=null)dec.release();
      ex.release();
    }
  }

  private static int[] pump(MediaExtractor ex,MediaCodec dec,SampleRange range,Flac out)throws IOException{
    int[] peaks=new int[82];
    boolean inputDone=false;
    long next=range.first;
    MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    short[] samples=new short[8192];
    int idle=0;
    while(next<range.last){
      if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
      if(++idle>500)throw new IOException("decoder timeout");
      if(!inputDone){
        int i=dec.dequeueInputBuffer(5000);
        if(i>=0){
          ByteBuffer in=dec.getInputBuffer(i);in.clear();
          int len=ex.readSampleData(in,0);
          if(len<0){dec.queueInputBuffer(i,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputDone=true;}
          else{dec.queueInputBuffer(i,0,len,ex.getSampleTime(),0);ex.advance();}
          idle=0;
        }
      }
      int j=dec.dequeueOutputBuffer(info,10000);
      if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
        MediaFormat f=dec.getOutputFormat();
        if(f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=1||f.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=range.rate||
          f.getInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)!=AudioFormat.ENCODING_PCM_16BIT)
          throw new IOException("unexpected PCM format");
      }
      if(j<0)continue;
      idle=0;
      try{
        if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
          ByteBuffer buf=dec.getOutputBuffer(j).order(ByteOrder.LITTLE_ENDIAN);
          buf.position(info.offset);buf.limit(info.offset+info.size);
          long frame=range.frameAt(info.presentationTimeUs);
          if(frame>next+1)throw new IOException("missing samples");
          int n=0;
          while(buf.remaining()>=2&&next<range.last){
            short value=buf.getShort();
            if(frame++<next)continue;
            if(out!=null){
              samples[n++]=value;
              if(n==samples.length){out.append(samples,n);n=0;}
            }else{
              int bin=range.bin(next);
              peaks[bin]=Math.max(peaks[bin],Math.abs((int)value));
            }
            next++;
          }
          if(out!=null&&n!=0)out.append(samples,n);
        }
      }finally{dec.releaseOutputBuffer(j,false);}
      if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)break;
    }
    if(next==range.first||range.last-next>range.rate/1000+1)throw new IOException("incomplete selection");
    return peaks;
  }
}
