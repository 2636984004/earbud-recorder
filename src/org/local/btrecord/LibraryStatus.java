package org.local.btrecord;

/** Stable UI values shared with flower.html. A receipt is the only path to SYNCED. */
final class LibraryStatus {
  static final int SYNCED=0, PENDING=1, UNKNOWN=2, LOCAL=3, PAUSED=4, FAILED=5;
  static int of(BackupQueue.Entry entry,boolean permitted,boolean failed){
    if(entry!=null&&entry.verified)return SYNCED;
    if(entry!=null&&!permitted)return PAUSED;
    if(failed)return FAILED;
    return entry==null?LOCAL:PENDING;
  }
  static String title(String hhmm){return "录音"+hhmm.replace(":","");}
}
