package org.local.btrecord;
import java.util.Locale;

enum SessionFace {
  OFF("耳机未待命","开启后用耳机键录音"),
  READY("耳机已待命","短按耳机键，开始录音"),
  LIVE("正在录音","短按耳机键也能停止"),
  SAVING("正在保存","正在写入本机");
  final String title,hint;
  SessionFace(String title,String hint){this.title=title;this.hint=hint;}
  static SessionFace of(boolean active,boolean recording,boolean saving){
    return saving?SAVING:recording?LIVE:active?READY:OFF;
  }
  static String time(long ms){
    long s=Math.max(0,ms)/1000;
    return s>=3600?String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60):
      String.format(Locale.ROOT,"%02d:%02d",s/60,s%60);
  }
}

