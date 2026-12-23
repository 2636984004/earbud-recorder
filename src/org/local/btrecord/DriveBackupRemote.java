package org.local.btrecord;

import java.io.IOException;
import java.io.InputStream;

/** Pass only a fresh token whose verified Google account matches the consent record. */
final class DriveBackupRemote implements BackupRunner.Remote {
  private final String account,token,cachedFolder;
  private String folder;
  DriveBackupRemote(String account,String token,String cachedFolder) {
    this.account=account;this.token=token;this.cachedFolder=cachedFolder;
  }
  @Override public String account(){return account;}
  @Override public String privateFolder()throws IOException {
    if(folder==null) folder=DriveTransport.ensureFolder(token,cachedFolder);
    return folder;
  }
  @Override public String newId()throws IOException {return DriveTransport.generateId(token);}
  @Override public void uploadAndVerify(BackupQueue.Entry e,InputStream in)throws IOException {
    DriveTransport.upload(token,e.folder,e.id,e.clip,"audio/flac",in,e.bytes);
  }
}
