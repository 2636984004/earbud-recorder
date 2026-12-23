package org.local.btrecord;

import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import static android.view.ViewGroup.LayoutParams.*;

final class Studio {
  static final int PAPER=0xfffffefa, INK=0xff291e3c, MUTED=0xff556072,
      TINT=0xffe3edff, ACCENT=0xff234cb0, RED=0xffab263c, WHITE=Color.WHITE;
  static final int EDGE=20, GAP=12, BODY=16, NOTE=13, TITLE=22, HIT=48;
  final Activity a;
  Studio(Activity a){this.a=a;}
  int dp(int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
  LinearLayout stack(){
    LinearLayout l=new LinearLayout(a);l.setOrientation(LinearLayout.VERTICAL);return l;
  }
  LinearLayout line(){
    LinearLayout l=new LinearLayout(a);l.setGravity(Gravity.CENTER_VERTICAL);return l;
  }
  void add(LinearLayout parent,View v,int top){
    LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT);
    p.topMargin=dp(top);parent.addView(v,p);
  }
  void flex(LinearLayout parent,View v){parent.addView(v,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));}
  TextView text(String s,int size,int color,boolean bold){
    TextView t=new TextView(a);t.setText(s);t.setTextSize(size);t.setTextColor(color);
    t.setTypeface(Typeface.create(Typeface.DEFAULT,bold?700:400,false));
    t.setIncludeFontPadding(false);t.setLineSpacing(dp(2),1);return t;
  }
  GradientDrawable shape(int color,int radius){
    GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
  }
  void touch(View v,int bg,int radius){
    StateListDrawable states=new StateListDrawable();
    states.addState(new int[]{-android.R.attr.state_enabled},shape(0xffdadde4,radius));
    GradientDrawable focus=shape(bg,radius);focus.setStroke(dp(3),bg==INK?0xffffbd43:ACCENT);
    states.addState(new int[]{android.R.attr.state_focused},focus);
    states.addState(new int[]{android.R.attr.state_selected},shape(TINT,radius));
    states.addState(new int[]{},shape(bg,radius));
    v.setFocusable(true);v.setMinimumHeight(dp(HIT));
    v.setBackground(new RippleDrawable(ColorStateList.valueOf(bg==INK?0x55ffffff:0x33254fa3),states,shape(WHITE,radius)));
  }
  TextView button(String s,int fg,int bg){
    TextView t=text(s,BODY,fg,true);touch(t,bg,28);t.setGravity(Gravity.CENTER);
    t.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{MUTED,fg}));
    t.setPadding(dp(18),dp(12),dp(18),dp(12));return t;
  }
  final class Sheet {
    final Dialog dialog=new Dialog(a);
    final LinearLayout body=stack();
    Sheet(String title,String message){
      dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
      ScrollView sc=new ScrollView(a);sc.addView(body);body.setPadding(dp(EDGE),dp(24),dp(EDGE),dp(18));
      sc.setBackground(shape(PAPER,28));dialog.setContentView(sc);dialog.setCanceledOnTouchOutside(true);
      Window w=dialog.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
      w.setDimAmount(.36f);w.setGravity(Gravity.CENTER);
      TextView h=text(title,TITLE,INK,true);h.setAccessibilityHeading(true);add(body,h,0);
      if(message!=null)add(body,text(message,BODY,MUTED,false),GAP);
    }
    Sheet action(String s,Runnable r){
      boolean danger=s.startsWith("删除");
      TextView b=button(s,danger?RED:INK,danger?0xffffe5e4:0xfff1ebfc);
      b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
      b.setOnClickListener(v->{dialog.dismiss();r.run();});add(body,b,9);return this;
    }
    void open(String close){
      TextView b=button(close,WHITE,INK);b.setOnClickListener(v->dialog.dismiss());add(body,b,16);
      dialog.show();Window w=dialog.getWindow();
      w.setLayout(Math.min(dp(440),a.getResources().getDisplayMetrics().widthPixels-dp(32)),WRAP_CONTENT);
    }
  }
}
