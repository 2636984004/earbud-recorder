package org.local.btrecord;

import java.io.IOException;
import java.io.InputStream;

/** One pending recording at a time; only the caller schedules retries. */
final class BackupRunner {
  interface Source { InputStream open(BackupQueue.Entry entry) throws IOException; }
  interface Remote {
    String account();
    String privateFolder() throws IOException;
    String newId() throws IOException;
    void uploadAndVerify(BackupQueue.Entry e, InputStream in) throws IOException;
  }
  interface Consent { boolean stillAllows(String account); }

  static void run(BackupQueue q,String account,Source source,Remote remote,Consent consent) throws IOException {
    run(q,account,null,source,remote,consent);
  }

  static void run(BackupQueue q,String account,String clip,Source source,Remote remote,Consent consent) throws IOException {
    if(account==null||account.isEmpty()||!account.equals(remote.account())||!consent.stillAllows(account))
      return;
    for(BackupQueue.Entry i:q.pending(account)){
      if(clip!=null&&!clip.equals(i.clip))continue;
      if(!consent.stillAllows(account))return;
      BackupQueue.Entry e=q.read(i.clip);
      if(e==null||!e.deletion.isEmpty())continue;
      try(InputStream in=source.open(e)) {
        if(in==null)throw new IOException("Local clip unavailable");
        if(e.id.isEmpty()){
          String folder=remote.privateFolder();
          String id=remote.newId();
          if(!consent.stillAllows(account))return;
          e=q.bind(e.clip,account,id,folder);
        }
        if(!consent.stillAllows(account))return;
        if(e==null||!q.read(i.clip).deletion.isEmpty())continue;
        remote.uploadAndVerify(e,in);
        q.verified(e.clip,account,e.id,e.folder,e.bytes);
      }
    }
  }
  private BackupRunner(){}
}
