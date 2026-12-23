package org.local.btrecord;

import android.accounts.Account;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.Toast;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;
import java.io.IOException;
import java.util.Collections;

final class DriveAuth {
  static final int REQUEST=61;
  static final String EMAIL="email";
  static final String SCOPE="https://www.googleapis.com/auth/drive.file";
  static SharedPreferences settings(Context c) {
    return c.getSharedPreferences(BackupCommit.SETTINGS,Context.MODE_PRIVATE);
  }
  static AuthorizationRequest request(String email) {
    AuthorizationRequest.Builder b=AuthorizationRequest.builder().setRequestedScopes(Collections.singletonList(new Scope(SCOPE)));
    if(email!=null&&!email.isEmpty())b.setAccount(new Account(email,"com.google"));
    return b.build();
  }
  static boolean enabled(Context c) {return settings(c).getBoolean(BackupCommit.ENABLED,false);}
  static boolean permits(Context c,String account) {
    return enabled(c)&&account!=null&&account.equals(settings(c).getString(BackupCommit.ACCOUNT,null));
  }
  static void connect(Activity a) {
    Studio ui=new Studio(a);
    ui.new Sheet("连接 Google 云盘","只自动上传连接后新保存的录音。本机原件保留，已有录音不会补传。")
      .action("继续连接",()->authorize(a)).open("取消");
  }
  private static void authorize(Activity a) {
    try {
      Identity.getAuthorizationClient(a).authorize(request(settings(a).getString(EMAIL,null))).addOnSuccessListener(a,r->{
        if(r.hasResolution()) {
          try{a.startIntentSenderForResult(r.getPendingIntent().getIntentSender(),REQUEST,null,0,0,0);}
          catch(Exception e){say(a,"无法打开 Google 授权");}
        } else finish(a,r);
      }).addOnFailureListener(a,e->say(a,"无法连接 Google，请确认 Google Play 服务可用"));
    }catch(RuntimeException e){say(a,"Google 授权不可用");}
  }
  static void result(Activity a,int status,Intent data) {
    if(status!=Activity.RESULT_OK||data==null){say(a,"未连接 Google 云盘");return;}
    try{finish(a,Identity.getAuthorizationClient(a).getAuthorizationResultFromIntent(data));}
    catch(Exception e){say(a,"Google 授权未完成");}
  }
  private static void finish(Activity a,AuthorizationResult r) {
    String token=r.getAccessToken();if(token==null||token.isEmpty()){say(a,"Google 未返回云盘授权");return;}
    new Thread(()->{
      try {
        String[] owner=DriveTransport.owner(token);
        SharedPreferences p=settings(a);
        String previous=p.getString(BackupCommit.ACCOUNT,null);
        if(previous!=null&&!previous.equals(owner[0])){say(a,"请使用最初连接的 Google 账号");return;}
        DriveTransport.ensureFolder(token,null);
        if(!p.edit().putString(EMAIL,owner[1]).putString(BackupCommit.ACCOUNT,owner[0]).putBoolean(BackupCommit.ENABLED,true).remove("problem").commit())
          throw new IOException("settings");
        DriveBackupJob.resumePending(a,owner[0]);
        say(a,"已连接 Google 云盘");
      }catch(Exception e){say(a,"已取得授权，但云盘连接未验证，请检查网络后重试");}
    },"next-drive-connect").start();
  }
  static void disable(Activity a) {
    settings(a).edit().putBoolean(BackupCommit.ENABLED,false).remove("problem").commit();
    DriveBackupJob.cancel(a);
    say(a,"已关闭自动备份。本地录音不变");
  }
  private static void say(Activity a,String s){a.runOnUiThread(()->{if(!a.isDestroyed())Toast.makeText(a,s,Toast.LENGTH_LONG).show();});}
}


