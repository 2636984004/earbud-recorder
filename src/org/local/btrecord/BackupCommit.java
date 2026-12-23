package org.local.btrecord;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.File;
import java.io.IOException;

/** Called only after a finalized FLAC is published or atomically retained locally. */
final class BackupCommit {
  static final String SETTINGS="drive_backup_owner";
  static final String ENABLED="enabled";
  static final String ACCOUNT="verified_account";
  private BackupCommit() {}

  static void afterSave(Context c,String clip,String source,long length) {
    try {
      SharedPreferences state=c.getSharedPreferences(SETTINGS,Context.MODE_PRIVATE);
      // No permission UI writes these values until Drive consent and account are verified.
      if(!state.getBoolean(ENABLED,false)) return;
      String verifiedAccount=state.getString(ACCOUNT,null);
      if(verifiedAccount==null||verifiedAccount.isEmpty()) return;
      if(enqueue(queue(c),true,verifiedAccount,clip,source,length)) DriveBackupJob.schedule(c,clip);
    } catch(IOException | RuntimeException e) {
      // Never claim local recording failed just because the backup queue could not be written.
      Log.w("NextBackup","Local recording retained; backup queue write failed",e);
    }
  }

  private static BackupQueue instance;
  static synchronized BackupQueue queue(Context c)throws IOException {
    if(instance==null)instance=new BackupQueue(new File(c.getFilesDir(),"drive-backup").toPath());
    return instance;
  }

  static boolean enqueue(BackupQueue queue,boolean optIn,String account,String clip,String source,long length)
      throws IOException {
    return queue.localCommitted(optIn,account,clip,source,length);
  }
}
