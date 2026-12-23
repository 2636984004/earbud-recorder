package org.local.btrecord;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
final public class BootReminder extends BroadcastReceiver {
  static final int ID=49;
  private static final String CHANNEL="earbud_next_restart";
  @Override public void onReceive(Context c,Intent i){
    if(i==null||!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())||
      !c.getSharedPreferences("settings",0).getBoolean("armedByOwner",false))return;
    if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return;
    NotificationManager n=c.getSystemService(NotificationManager.class);
    if(n==null||!n.areNotificationsEnabled())return;
    n.createNotificationChannel(new NotificationChannel(CHANNEL,"重启后恢复待命",NotificationManager.IMPORTANCE_LOW));
    Intent open=new Intent(c,MainActivity.class).setAction("org.local.btrecord.next.RESUME_AFTER_BOOT");
    PendingIntent tap=PendingIntent.getActivity(c,49,open,PendingIntent.FLAG_IMMUTABLE);
    n.notify(ID,new Notification.Builder(c,CHANNEL).setContentTitle("耳机录音")
        .setContentText("点一下恢复耳机待命").setSmallIcon(org.local.btrecord.next.R.drawable.ic_stat_flower)
        .setAutoCancel(true).setContentIntent(tap).build());
  }
}

