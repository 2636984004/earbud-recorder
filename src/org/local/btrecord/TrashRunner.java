package org.local.btrecord;

import java.io.IOException;

/** Run one confirmed removal, serially with uploads. The remote adapter must read back trash state. */
final class TrashRunner {
  interface Remote { void trashAndVerify(BackupQueue.Entry e,BackupRunner.Consent consent)throws IOException; }
  static void run(BackupQueue q,String account,String clip,BackupRunner.Consent consent,Remote remote)throws IOException{
    BackupQueue.Entry e=q.read(clip);
    if(e==null||!e.account.equals(account)||!"queued".equals(e.deletion)||!consent.stillAllows(account))return;
    if(e.id.isEmpty()||e.folder.isEmpty())throw new IOException("missing remote removal identity");
    remote.trashAndVerify(e,consent);
    q.trashed(e);
  }
  private TrashRunner(){}
}
