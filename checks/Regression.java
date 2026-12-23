package org.local.btrecord;
import java.io.*;
import java.nio.file.*;
import static org.local.btrecord.SessionFace.*;

public class Regression {
  static int checks;
  static void check(boolean ok,String name){
    if(!ok)throw new AssertionError(name);
    System.out.println("PASS "+name);checks++;
  }
  public static void main(String[] args)throws Exception{
    check(of(false,false,false)==OFF,"off");
    check(of(true,false,false)==READY,"ready");
    check(of(true,true,false)==LIVE,"recording");
    check(of(false,false,true)==SAVING,"saving after service exit");
    check(time(59999).equals("00:59")&&time(60000).equals("01:00"),"minute boundary");
    check(time(3600000).equals("1:00:00")&&time(360000000).equals("100:00:00"),"hour boundary");
    check(ClipDuration.label(0).equals("时长未知")&&ClipDuration.label(800).equals("不到 1 秒"),"short/unknown clips");
    Path tmp=Files.createTempDirectory(Paths.get(args[0]),"synthetic-");
    File file=tmp.resolve("sample.flac").toFile();
    short[] pcm=new short[16000];
    for(int i=0;i<pcm.length;i++)pcm[i]=(short)(12000*Math.sin(i*.17));
    try(Flac f=new Flac(file,16000)){f.append(pcm,pcm.length);}
    byte[] bytes=Files.readAllBytes(file.toPath());
    check(bytes.length>42&&bytes[0]=='f'&&bytes[3]=='C',"FLAC output");
    BackupQueue q=new BackupQueue(tmp);String clip="耳机录音Next_test.flac";
    check(!q.localCommitted(false,"a",clip,"sample",bytes.length),"disabled");
    check(q.localCommitted(true,"a",clip,"sample",bytes.length),"new local commit");
    check(!q.localCommitted(true,"a",clip,"sample",bytes.length),"duplicate commit");
    check(LibraryStatus.of(null,true,false)==LibraryStatus.LOCAL,"no receipt is local");
    check(LibraryStatus.of(q.read(clip),true,false)==LibraryStatus.PENDING,"queued is pending");
    check(LibraryStatus.of(q.read(clip),true,true)==LibraryStatus.FAILED,"per-clip error");
    check(LibraryStatus.of(q.read(clip),false,false)==LibraryStatus.PAUSED,"disabled pending paused");
    check(LibraryStatus.title("09:28").equals("录音0928"),"six character local name");
    SampleRange span=new SampleRange(6000,25000,44100);
    check(span.last-span.first==19*44100&&span.frameAt(6000000)==span.first,"19 second selection");
    check(span.bin(span.first)==0&&span.bin(span.last-1)==81,"waveform endpoints");
    boolean bad=false;
    try{new SampleRange(25000,6000,44100);}catch(IllegalArgumentException e){bad=true;}
    check(bad,"reject reversed selection");
    int[] calls={0};
    BackupRunner.Remote remote=new BackupRunner.Remote(){
      public String account(){return "a";}
      public String privateFolder(){return "folder";}
      public String newId(){return "id";}
      public void uploadAndVerify(BackupQueue.Entry e,InputStream in)throws IOException{
        calls[0]++;if(!java.util.Arrays.equals(bytes,in.readAllBytes()))throw new IOException();
      }
    };
    BackupRunner.Source src=e->new ByteArrayInputStream(bytes);
    BackupRunner.run(q,"b",src,remote,x->true);
    BackupRunner.run(q,"a",src,remote,x->false);
    check(calls[0]==0,"account mismatch and revoked consent");
    BackupRunner.run(q,"a",src,remote,x->true);
    BackupRunner.run(q,"a",src,remote,x->true);
    check(calls[0]==1&&q.pending("a").isEmpty()&&q.read(clip).verified,"one verified mock transfer");
    check(LibraryStatus.of(q.read(clip),true,false)==LibraryStatus.SYNCED,"sync only after receipt");
    String untouched="耳机录音Next_sameTitle.flac";
    q.localCommitted(true,"a",untouched,"other",bytes.length);
    q.bind(untouched,"a","other","folder");
    q.verified(untouched,"a","other","folder",bytes.length);
    boolean wrongSource=false;
    try{q.remove(clip,"other",()->{throw new AssertionError("wrong source");});}catch(IOException ex){wrongSource=true;}
    check(wrongSource&&q.read(clip).deletion.isEmpty(),"refuses wrong local identity before deleting");
    check(q.remove(clip,"sample",()->false)==BackupQueue.RemoveResult.FAILED
        &&q.read(clip).deletion.isEmpty(),"local failure does not queue cloud deletion");
    check(q.remove(clip,"sample",()->true)==BackupQueue.RemoveResult.CLOUD_PENDING
        &&q.read(clip).deletion.equals("queued"),"confirmed removal queued with old backup ID");
    BackupQueue reopened=new BackupQueue(tmp);
    check(reopened.removals("a").size()==1&&reopened.pending("a").isEmpty(),"pending removal survives restart, no reupload");
    check(reopened.bind(clip,"a","id","folder")==null,"an upload cannot reserve a deleted recording again");
    java.util.Set<String> mockTrash=new java.util.HashSet<>();
    int[] deletions={0};
    TrashRunner.Remote mock=(x,consent)->{
      if(!consent.stillAllows(x.account))throw new IOException("no consent");
      deletions[0]++;
      if(!x.id.equals("id")||!x.folder.equals("folder"))throw new AssertionError("wrong remote file");
      mockTrash.add(x.id);
      if(deletions[0]==1)throw new IOException("lost response / offline");
    };
    TrashRunner.run(reopened,"b",clip,x->true,mock);
    TrashRunner.run(reopened,"a",clip,x->false,mock);
    check(deletions[0]==0,"wrong account and revoked consent prevent cloud write");
    try{TrashRunner.run(reopened,"a",clip,x->true,mock);throw new AssertionError("missing failure");}catch(IOException expected){}
    check(reopened.removals("a").size()==1&&mockTrash.size()==1,"lost response stays queued until readback");
    TrashRunner.run(reopened,"a",clip,x->true,mock);
    TrashRunner.run(reopened,"a",clip,x->true,mock);
    check(reopened.removals("a").isEmpty()&&deletions[0]==2&&mockTrash.equals(java.util.Collections.singleton("id"))
        &&reopened.read(untouched).deletion.isEmpty(),"retries same file only; second recording left intact");
    String interrupted="耳机录音Next_interrupted.flac";
    reopened.localCommitted(true,"a",interrupted,"interrupted",bytes.length);
    reopened.bind(interrupted,"a","intId","folder");
    try{reopened.remove(interrupted,"interrupted",()->{throw new IOException("interrupted");});}catch(IOException expected){}
    TrashRunner.run(reopened,"a",interrupted,x->true,mock);
    check(reopened.read(interrupted).deletion.equals("prepared")&&deletions[0]==2,"interrupted local removal cannot touch Drive");
    reopened.recoverRemoval(reopened.read(interrupted),true);
    check(reopened.read(interrupted).deletion.equals("queued"),"confirmed missing original allows crash recovery");
    String noCloud="耳机录音Next_local.flac";
    reopened.localCommitted(true,"a",noCloud,"onlyLocal",bytes.length);
    check(reopened.remove(noCloud,"onlyLocal",()->true)==BackupQueue.RemoveResult.LOCAL_ONLY
        &&reopened.read(noCloud).deletion.equals("done")&&reopened.pending("a").isEmpty(),"only-local unsent item cannot upload after deletion");
    System.out.println(checks+" checks passed. "+file);
  }
}

