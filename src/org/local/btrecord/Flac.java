package org.local.btrecord;
import java.io.*;
import java.security.MessageDigest;
final class Flac implements Closeable {
  static final int BLOCK=1024;
  private final RandomAccessFile out;
  private final MessageDigest md5;
  private final short[] block=new short[BLOCK];
  private int used,frame,minFrame=Integer.MAX_VALUE,maxFrame;
  private long samples;
  private final int rate;
  Flac(File file,int rate)throws IOException{
    this.rate=rate;
    try{md5=MessageDigest.getInstance("MD5");}catch(Exception e){throw new IOException(e);}
    out=new RandomAccessFile(file,"rw");
    try{out.setLength(0);out.writeInt(0x664c6143);out.writeInt(0x80000022);
      out.writeShort(BLOCK);out.writeShort(BLOCK);out.write(new byte[6]);
      out.writeLong(((long)rate<<44)|(15L<<36));out.write(new byte[16]);
    }catch(IOException e){out.close();throw e;}
  }
  void append(short[] data,int n)throws IOException{
    for(int i=0;i<n;i++){short s=data[i];md5.update((byte)s);md5.update((byte)(s>>8));block[used++]=s;if(used==BLOCK)writeBlock();}
  }
  private void writeBlock()throws IOException{
    if(used==0)return;
    ByteArrayOutputStream b=new ByteArrayOutputStream();
    b.write(0xff);b.write(0xf8);b.write(0x70);b.write(8);
    writeNumber(b,frame++);b.write((used-1)>>8);b.write(used-1);b.write(crc(b.toByteArray(),8,7));
    Bits bits=new Bits(b);
    boolean constant=true;for(int i=1;i<used;i++)if(block[i]!=block[0]){constant=false;break;}
    if(constant){bits.put(0,8);bits.put(block[0],16);}
    else{
      int kBest=-1,best=16*used;
      for(int k=0;k<15;k++){
        int cost=26;
        for(int i=1;i<used&&cost<best;i++){
          int n=block[i]-block[i-1],zig=(n<<1)^(n>>31);cost+=(zig>>>k)+1+k;
        }
        if(cost<best){best=cost;kBest=k;}
      }
      if(kBest<0){bits.put(2,8);for(int i=0;i<used;i++)bits.put(block[i],16);}
      else{
        bits.put(0x12,8);bits.put(block[0],16);bits.put(0,6);bits.put(kBest,4);
        for(int i=1;i<used;i++){int n=block[i]-block[i-1],zig=(n<<1)^(n>>31);
          for(int z=zig>>>kBest;z>0;z--)bits.put(0,1);bits.put(1,1);bits.put(zig,kBest);}
      }
    }
    bits.flush();byte[] payload=b.toByteArray();out.write(payload);out.writeShort(crc(payload,16,0x8005));
    minFrame=Math.min(minFrame,payload.length+2);maxFrame=Math.max(maxFrame,payload.length+2);samples+=used;used=0;
  }
  private static void writeNumber(ByteArrayOutputStream b,int v){
    if(v<128){b.write(v);return;}int bytes=2;
    while(bytes<6&&v>=(1L<<(5*bytes+1)))bytes++;
    b.write(((0xff<<(8-bytes))&255)|(v>>>(6*(bytes-1))));
    for(int i=bytes-2;i>=0;i--)b.write(0x80|((v>>>(6*i))&63));
  }
  private static int crc(byte[] data,int bits,int poly){
    int c=0,mask=(1<<bits)-1,top=1<<(bits-1);
    for(byte x:data){c^=(x&255)<<(bits-8);for(int j=0;j<8;j++)c=((c<<1)^((c&top)==0?0:poly))&mask;}
    return c;
  }
  private void u24(int n)throws IOException{out.writeByte(n>>>16);out.writeByte(n>>>8);out.writeByte(n);}
  public void close()throws IOException{
    try{writeBlock();out.seek(12);u24(samples==0?0:minFrame);u24(maxFrame);
      out.writeLong(((long)rate<<44)|(15L<<36)|samples);out.write(md5.digest());
    }finally{out.close();}
  }
  private static final class Bits{
    final ByteArrayOutputStream b;int v,count;
    Bits(ByteArrayOutputStream b){this.b=b;}
    void put(int n,int size){for(int i=size-1;i>=0;i--){v=(v<<1)|((n>>>i)&1);if(++count==8){b.write(v);v=0;count=0;}}}
    void flush(){if(count>0)put(0,8-count);}
  }
}
