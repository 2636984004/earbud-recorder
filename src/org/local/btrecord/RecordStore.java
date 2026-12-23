package org.local.btrecord;
import android.content.*;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.*;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
final class RecordStore {
  private static final String FOLDER="Download/耳机录音 Next/";
  private static final String PREFIX="耳机录音Next_";
  static class Clip {
    final Uri uri;final File file;final String title,name;final long time;
    Clip(Uri uri,File file,String name,long time){this.uri=uri;this.file=file;this.name=name;this.time=time;title="耳机录音";}
  }
  private static Uri root(){return MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);}
  static String mime(String n){return n.endsWith(".flac")?"audio/flac":"audio/mp4";}
  static long duration(Context c,Clip clip){
    MediaMetadataRetriever r=new MediaMetadataRetriever();
    try{if(clip.uri!=null)r.setDataSource(c,clip.uri);else r.setDataSource(clip.file.getAbsolutePath());
      return Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));}
    catch(Exception e){return -1;}finally{try{r.release();}catch(Exception ignored){}}
  }
  static String save(Context c,File input)throws IOException {return publish(c,input,true);}
  static String saveSelection(Context c,File input)throws IOException {return publish(c,input,false);}
  private static String publish(Context c,File input,boolean original)throws IOException {
    String name=PREFIX+new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.ROOT).format(new Date())+"_"+UUID.randomUUID()+".flac";
    ContentResolver r=c.getContentResolver();Uri row=null;
    try{
      ContentValues values=new ContentValues();
      values.put(MediaStore.MediaColumns.DISPLAY_NAME,name);values.put(MediaStore.MediaColumns.MIME_TYPE,mime(name));
      values.put(MediaStore.MediaColumns.RELATIVE_PATH,FOLDER);values.put(MediaStore.MediaColumns.IS_PENDING,1);
      row=r.insert(root(),values);if(row==null)throw new IOException("insert");
      try(InputStream in=new FileInputStream(input);OutputStream out=r.openOutputStream(row,"w")){transfer(in,out);}
      try(ParcelFileDescriptor p=r.openFileDescriptor(row,"r")){if(p==null||p.getStatSize()!=input.length())throw new IOException("size");}
      values.clear();values.put(MediaStore.MediaColumns.IS_PENDING,0);
      if(r.update(row,values,null,null)!=1)throw new IOException("publish");
    }catch(Exception e){
      if(row!=null)try{r.delete(row,null,null);}catch(Exception ignored){}
      File fallback=new File(c.getFilesDir(),name);
      Files.move(input.toPath(),fallback.toPath());
      if(original)LocalCopy.enqueue(c,null,fallback,name);
      if(original)BackupCommit.afterSave(c,name,fallback.toURI().toString(),fallback.length());
      return "已保存到 App 内";
    }
    long bytes=input.length();input.delete();if(original)LocalCopy.enqueue(c,row,null,name);if(original)BackupCommit.afterSave(c,name,row.toString(),bytes);return "已保存到 下载 / 耳机录音 Next";
  }
  static void transfer(InputStream in,OutputStream out)throws IOException{
    if(in==null||out==null)throw new IOException("stream unavailable");
    byte[] bytes=new byte[65536];int n;
    while((n=in.read(bytes))!=-1)out.write(bytes,0,n);
  }
  static List<Clip> list(Context c){
    List<Clip> out=new ArrayList<>();
    try(Cursor r=c.getContentResolver().query(root(),new String[]{"_id","_display_name","date_added"},
        "relative_path=? AND is_pending=0",new String[]{FOLDER},null)){
      while(r!=null&&r.moveToNext()){
        String n=r.getString(1);if(own(n))out.add(new Clip(ContentUris.withAppendedId(root(),r.getLong(0)),null,n,r.getLong(2)*1000));
      }
    }catch(RuntimeException ignored){}
    File[] files=c.getFilesDir().listFiles((folder,n)->own(n));
    if(files!=null)for(File f:files)out.add(new Clip(null,f,f.getName(),f.lastModified()));
    out.sort((a,b)->Long.compare(b.time,a.time));return out;
  }
  private static boolean own(String n){return n!=null&&n.startsWith(PREFIX)&&n.endsWith(".flac");}
}

