package dev.aict.container;

import android.app.*;
import android.os.*;
import android.view.*;
import org.json.JSONObject;

/** Process-local, on-demand draw timing. Never reads hierarchy contents or pixels. */
final class RenderWatch implements Application.ActivityLifecycleCallbacks, ViewTreeObserver.OnDrawListener {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static RenderWatch instance;
    private final java.util.Set<Activity> resumed =
        java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Activity,Boolean>());
    private View root;
    private Activity owner;
    private ViewTreeObserver observer;
    private NativeRuntime.Reply reply;
    private String id;
    private final QuietClock clock = new QuietClock();
    private final Runnable poll = this::check;
    static void install(Application app) {
        if (instance == null) app.registerActivityLifecycleCallbacks(instance = new RenderWatch());
    }
    static void start(String id, JSONObject p, NativeRuntime.Reply reply) {
        int quiet = p.optInt("quietMs", 120), timeout = p.optInt("timeoutMs", 2000);
        boolean next = p.optBoolean("requireDraw", false);
        UI.post(() -> {
            if (instance == null || instance.reply != null || quiet < 32 || quiet > 1000 ||
                    timeout < quiet || timeout > 10000) {
                reply.send(NativeRuntime.error(id,new IllegalStateException("Unavailable, busy or invalid timing")));
                return;
            }
            instance.begin(id,reply,quiet,timeout,next);
        });
    }
    private boolean allowed() {
        if (owner == null || !resumed.contains(owner) || owner.isFinishing() || owner.isDestroyed()) return false;
        Window w = owner.getWindow();
        return w != null && (w.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) == 0
            && root != null && w.peekDecorView() == root && root.isAttachedToWindow()
            && root.hasWindowFocus() && root.isShown() && root.getWindowVisibility() == View.VISIBLE
            && observer != null && observer.isAlive() && root.getViewTreeObserver() == observer;
    }
    private void begin(String key, NativeRuntime.Reply cb,int quiet,int timeout,boolean next) {
        id=key; reply=cb;
        for (Activity a: resumed) if (a.hasWindowFocus()) {
            if (owner != null) { finish("skipped"); return; }
            owner=a;
        }
        if (owner != null && owner.getWindow()!=null) root=owner.getWindow().peekDecorView();
        if (root!=null) observer=root.getViewTreeObserver();
        if (!allowed()) { finish("skipped"); return; }
        clock.reset(SystemClock.uptimeMillis(),quiet,timeout,next);
        observer.addOnDrawListener(this);
        check();
    }
    @Override public void onDraw() {
        if (reply==null || blocked) return;
        if (!allowed()) { blocked=true; UI.post(poll); return; }
        clock.draw(SystemClock.uptimeMillis());
    }
    private boolean blocked;
    private void check() {
        if (reply==null) return;
        if (blocked || !allowed()) { finish("skipped"); return; }
        long delay=clock.delay(SystemClock.uptimeMillis());
        if (delay<=0) finish(delay==0?"idle":"timeout");
        else UI.postDelayed(poll,Math.min(50,delay));
    }
    private void finish(String status) {
        UI.removeCallbacks(poll);
        if (observer!=null && observer.isAlive()) observer.removeOnDrawListener(this);
        NativeRuntime.Reply cb=reply;
        reply=null; root=null; owner=null; observer=null; blocked=false;
        JSONObject result=new JSONObject();
        try {
            result.put("status",status).put("scope","app");
            if (!status.equals("skipped")) result.put("draws",clock.draws);
        } catch(Exception e) { cb.send(NativeRuntime.error(id,e)); return; }
        cb.send(NativeRuntime.ok(id,result));
    }
    public void onActivityResumed(Activity a){resumed.add(a);}
    public void onActivityPaused(Activity a){resumed.remove(a); if(owner==a) finish("skipped");}
    public void onActivityDestroyed(Activity a){onActivityPaused(a);}
    public void onActivityCreated(Activity a,Bundle b){}
    public void onActivityStarted(Activity a){}
    public void onActivityStopped(Activity a){onActivityPaused(a);}
    public void onActivitySaveInstanceState(Activity a,Bundle b){}
}
