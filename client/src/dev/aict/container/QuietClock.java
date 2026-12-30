package dev.aict.container;

final class QuietClock {
    private long due, deadline;
    private int quiet;
    int draws;
    void reset(long now,int ms,int timeout,boolean next) {
        quiet=ms; due=next?Long.MAX_VALUE:now+ms; deadline=now+timeout; draws=0;
    }
    void draw(long now) { draws++; due=now+quiet; }
    // Zero means quiet, negative means deadline elapsed.
    long delay(long now) {
        if (due<=deadline && now>=due) return 0;
        if (now>=deadline) return -1;
        return Math.min(deadline,due)-now;
    }
}
