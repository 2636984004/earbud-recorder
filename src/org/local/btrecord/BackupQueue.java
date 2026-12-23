package org.local.btrecord;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.StandardCopyOption.*;

// Single-process queue. No timers, credentials, or audio bytes.
final class BackupQueue {
  private final Path dir;
  BackupQueue(Path dir)throws IOException {this.dir=Files.createDirectories(dir);}
  static final class Entry {
    final String clip,account,source,id,folder;
    final long bytes;
    final boolean verified;
    final String deletion;
    Entry(String clip,String account,String source,long bytes,String id,String folder,boolean verified){
      this(clip,account,source,bytes,id,folder,verified,"");
    }
    Entry(String clip,String account,String source,long bytes,String id,String folder,boolean verified,String deletion){
      this.clip=clip;this.account=account;this.source=source;this.bytes=bytes;this.id=id;this.folder=folder;this.verified=verified;this.deletion=deletion;
    }
    Entry deleting(String state){return new Entry(clip,account,source,bytes,id,folder,verified,state);
    }
  }
  synchronized boolean localCommitted(boolean optedIn,String account,String clip,String source,long bytes)throws IOException{
    if(!optedIn||account==null||account.trim().isEmpty())return false;
    if(clip==null||!clip.matches("耳机录音Next_[^/\\\\]+[.]flac")||source==null||source.isEmpty()||bytes<=0)return false;
    Entry old=read(clip);
    if(old!=null){
      if(!old.account.equals(account)||!old.source.equals(source)||old.bytes!=bytes)throw new IOException("clip collision");
      return false;
    }
    persist(new Entry(clip,account,source,bytes,"","",false));return true;
  }
  synchronized List<Entry> pending(String account)throws IOException{
    List<Entry> all=new ArrayList<>();
    try(DirectoryStream<Path> files=Files.newDirectoryStream(dir,"*.entry")){
      for(Path p:files){Entry e=readFile(p);if(e.account.equals(account)&&!e.verified&&e.deletion.isEmpty())all.add(e);}
    }
    return all;
  }
  synchronized Entry bind(String clip,String account,String id,String folder)throws IOException {
    Entry e=need(clip,account);
    if(!e.deletion.isEmpty())return null;
    if(id==null||id.isEmpty()||folder==null||folder.isEmpty())throw new IOException("missing remote identity");
    if(!e.id.isEmpty()){
      if(!id.equals(e.id)||!folder.equals(e.folder))throw new IOException("remote identity already reserved");
      return e;
    }
    Entry reserved=new Entry(e.clip,e.account,e.source,e.bytes,id,folder,false);persist(reserved);return reserved;
  }
  synchronized void verified(String clip,String account,String readId,String readFolder,long readSize)throws IOException{
    Entry e=need(clip,account);
    if(e.id.isEmpty()||!e.id.equals(readId)||!e.folder.equals(readFolder)||e.bytes!=readSize)
      throw new IOException("remote verification mismatch");
    if(e.deletion.isEmpty())persist(new Entry(e.clip,e.account,e.source,e.bytes,e.id,e.folder,true));
  }
  interface LocalRemove { boolean remove() throws IOException; }
  enum RemoveResult { FAILED, LOCAL_ONLY, CLOUD_PENDING }
  synchronized RemoveResult remove(String clip,String source,LocalRemove local)throws IOException{
    Entry e=read(clip);
    if(e==null)return local.remove()?RemoveResult.LOCAL_ONLY:RemoveResult.FAILED;
    if(!e.source.equals(source))throw new IOException("Unexpected recording identity");
    if("queued".equals(e.deletion))return RemoveResult.CLOUD_PENDING;
    if("done".equals(e.deletion))return RemoveResult.LOCAL_ONLY;
    persist(e.deleting("prepared"));
    if(!local.remove()){persist(e.deleting(""));return RemoveResult.FAILED;}
    return localRemoved(e);
  }
  private RemoveResult localRemoved(Entry e)throws IOException{
    boolean hasRemote=!e.id.isEmpty();
    persist(e.deleting(hasRemote?"queued":"done"));
    return hasRemote?RemoveResult.CLOUD_PENDING:RemoveResult.LOCAL_ONLY;
  }
  synchronized void recoverRemoval(Entry prepared,boolean localMissing)throws IOException{
    Entry e=need(prepared.clip,prepared.account);
    if(!"prepared".equals(e.deletion)||!e.source.equals(prepared.source))return;
    if(localMissing)localRemoved(e);
    // If the local clip still exists, leave the intent staged; user can retry in the list.
  }
  synchronized List<Entry> removals(String account)throws IOException{
    List<Entry> all=new ArrayList<>();
    try(DirectoryStream<Path> files=Files.newDirectoryStream(dir,"*.entry")){
      for(Path p:files){
        Entry e=readFile(p);
        if((account==null||e.account.equals(account))&&("prepared".equals(e.deletion)||"queued".equals(e.deletion)))all.add(e);
      }
    }
    return all;
  }
  synchronized void trashed(Entry expected)throws IOException{
    Entry e=need(expected.clip,expected.account);
    if(!"queued".equals(e.deletion)||!e.id.equals(expected.id)||!e.folder.equals(expected.folder))
      throw new IOException("Remote deletion identity changed");
    persist(e.deleting("done"));
  }
  private Entry need(String clip,String account)throws IOException{
    Entry e=read(clip);
    if(e==null||!e.account.equals(account))throw new IOException("wrong account");
    return e;
  }
  synchronized Entry read(String clip)throws IOException{
    Path p=path(clip);return !Files.exists(p)?null:readFile(p);
  }
  private Path path(String clip){
    return dir.resolve(Base64.getUrlEncoder().withoutPadding().encodeToString(clip.getBytes(java.nio.charset.StandardCharsets.UTF_8))+".entry");
  }
  private Entry readFile(Path p)throws IOException{
    Properties m=new Properties();
    try(InputStream in=Files.newInputStream(p)){m.load(in);}
    return new Entry(m.getProperty("clip"),m.getProperty("account"),m.getProperty("source"),
      Long.parseLong(m.getProperty("size")),m.getProperty("driveId"),m.getProperty("folder"),Boolean.parseBoolean(m.getProperty("verified")),m.getProperty("deletion",""));
  }
  private void persist(Entry e)throws IOException{
    Properties m=new Properties();
    m.setProperty("clip",e.clip);m.setProperty("account",e.account);m.setProperty("source",e.source);
    m.setProperty("size",Long.toString(e.bytes));m.setProperty("driveId",e.id);m.setProperty("folder",e.folder);
    m.setProperty("verified",Boolean.toString(e.verified));m.setProperty("deletion",e.deletion);
    Path t=Files.createTempFile(dir,"staged-",".tmp");
    try{
      try(FileOutputStream out=new FileOutputStream(t.toFile())){m.store(out,null);out.getFD().sync();}
      Files.move(t,path(e.clip),ATOMIC_MOVE,REPLACE_EXISTING);
    }finally{Files.deleteIfExists(t);}
  }
}
