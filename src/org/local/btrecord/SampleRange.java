package org.local.btrecord;

final class SampleRange {
  final long first,last;
  final int rate;
  SampleRange(long from,long to,int rate){
    if(from<0||to<=from||rate<=0||to>Long.MAX_VALUE/rate)throw new IllegalArgumentException();
    this.rate=rate;
    first=from*rate/1000;
    last=to*rate/1000;
    if(last<=first)throw new IllegalArgumentException();
  }
  long frameAt(long us){return Math.round(us*(rate/1000000d));}
  int bin(long frame){return (int)Math.min(81,Math.max(0,(frame-first)*82/(last-first)));}
}

