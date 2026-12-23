package org.local.btrecord;
import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
final class LocalCopy{
  private static final String KEY="localRecordingFolder";
  private static final ExecutorService jobs=Executors.newSingleThreadExecutor();
  static volatile String latest="";
  static Uri folder(Context c){
    String v=c.getSharedPreferences("settings",0).getString(KEY,null);return v==null?null:Uri.parse(v);
  }
  static String label(Uri tree){String s=DocumentsContract.getTreeDocumentId(tree);return s.substring(s.indexOf(':')+1);}
  static void configure(Context c,Uri tree,int flags){
    if(tree==null||!"com.android.externalstorage.documents".equals(tree.getAuthority())||!DocumentsContract.isTreeUri(tree)||label(tree).trim().isEmpty())throw new IllegalArgumentException();
    int mode=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    if((flags&mode)!=mode)throw new IllegalArgumentException();
    c.getContentResolver().takePersistableUriPermission(tree,mode);
    c.getSharedPreferences("settings",0).edit().putString(KEY,tree.toString()).apply();latest="";
  }
  static void disable(Context c){c.getSharedPreferences("settings",0).edit().remove(KEY).apply();latest="";}
  private static byte[] digest(InputStream in,OutputStream out)throws Exception{
    if(in==null)throw new IOException();
    MessageDigest m=MessageDigest.getInstance("SHA-256");byte[] b=new byte[65536];int n;long size=0;
    while((n=in.read(b))!=-1){if(out!=null)out.write(b,0,n);m.update(b,0,n);size+=n;}
    if(size<=0)throw new IOException();
    return m.digest();
  }
  static void enqueue(Context c,Uri src,File file,String name){
    Context app=c.getApplicationContext();Uri tree=folder(app);if(tree==null)return;
    jobs.execute(()->{
      if(!tree.equals(folder(app)))return;
      ContentResolver r=app.getContentResolver();Uri staged=null;String outcome;
      try{
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        staged=DocumentsContract.createDocument(r,parent,"application/octet-stream","pending-"+UUID.randomUUID()+".tmp");
        if(staged==null)throw new IOException("create");
        byte[] expected;
        try(InputStream in=src!=null?r.openInputStream(src):new FileInputStream(file);OutputStream out=r.openOutputStream(staged,"wt")){
          if(out==null)throw new IOException();expected=digest(in,out);
        }
        try(InputStream in=r.openInputStream(staged)){if(!Arrays.equals(expected,digest(in,null)))throw new IOException("verify");}
        if(!tree.equals(folder(app)))throw new IOException("destination switched");
        Uri renamed=DocumentsContract.renameDocument(r,staged,name);
        if(renamed==null)throw new IOException("rename");staged=renamed;
        try(InputStream in=r.openInputStream(renamed)){if(!Arrays.equals(expected,digest(in,null)))throw new IOException("verify");}
        staged=null;outcome="已另存到 "+label(tree);
      }catch(Exception e){outcome="另存失败，原录音仍保留";}
      finally{if(staged!=null)try{DocumentsContract.deleteDocument(r,staged);}catch(Exception ignored){}}
      if(tree.equals(folder(app)))latest=outcome;
    });
  }
}
