package org.local.btrecord;
import java.util.Locale;
final class ClipDuration {
  static String label(long millis){
    if(millis<=0)return "时长未知";
    if(millis<1000)return "不到 1 秒";
    long s=millis/1000;
    return s>=3600?String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60):
      String.format(Locale.ROOT,"%d:%02d",s/60,s%60);
  }
}
