package dev.aict.container;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import android.webkit.CookieManager;
import android.widget.*;
import android.view.*;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.*;
import java.lang.reflect.Method;
import java.net.*;
import java.util.*;
import java.util.concurrent.Executor;

public final class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private TextView status;
    private WebView web;
    private WebView home;
    private WebView downloadsPage;
    private VoiceTelecom voiceTelecom;
    private LegacyVoiceAudio legacyAudio;
    private int legacyGeneration;
    private FrameLayout pages;
    private LinearLayout tabs;
    private TextView title;
    private ImageButton back, forward, reload, quickActions, allTabs;
    private LinearLayout homeChip, topBar, bottomBar;
    private TextView homeLabel;
    private ImageView connectionIcon;
    private View topDivider, bottomDivider;
    private HorizontalScrollView tabScroll;
    private ProgressBar progressBar;
    private boolean dark;
    private int surface, ink, muted, accent, selected, divider;
    private final HashMap<Tab, TabItem> tabItems = new HashMap<>();
    private final HashSet<WebView> loading = new HashSet<>();
    // Accessed only on the Android main thread by the two activities.
    private static final ArrayDeque<String> sharedDrafts = new ArrayDeque<>();
    private static boolean deliveringSharedDraft;
    private static String assistantRequest;
    private static long assistantDeadline;
    private boolean checkingAssistant;
    private String assistantRefreshed;
    private boolean entryLoaded;
    private int appliedProxy;
    private boolean applyingProxy;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest webPermission;
    private GeolocationPermissions.Callback locationCallback;
    private String locationOrigin;
    private final class Tab {
        final String id = UUID.randomUUID().toString();
        WebView view;
        String url, title, lease;
        int x, y;
        long idle, expires;
        boolean pinned, probing, restoring;
        Tab(WebView v) { view = v; }
        boolean leased() { return lease != null && expires > SystemClock.elapsedRealtime(); }
        String address() { return view == null || restoring ? url : view.getUrl(); }
        String label() {
            String name = view == null || restoring ? title : view.getTitle();
            return (view == null ? "休眠 · " : pinned ? "固定 · " : "") +
                (name == null || name.trim().isEmpty() ? "新标签页" : name);
        }
        WebView wake() {
            if (view != null) return view;
            view = createWebView();
            view.setVisibility(View.GONE);
            pages.addView(view,new FrameLayout.LayoutParams(-1,-1));
            restoring = true;
            idle = SystemClock.elapsedRealtime();
            loading.add(view);
            view.loadUrl(url);
            updateTabs();
            return view;
        }
        boolean eligible() {
            return view != null && view != home && view != web && view != downloadsPage &&
                !pinned && !leased() && !restoring && !loading.contains(view) &&
                fileCallback == null && webPermission == null && locationCallback == null &&
                origin(address()) != null;
        }
        void sleepIfSafe() {
            if (!eligible() || probing) return;
            probing = true;
            WebView old = view;
            String target = address();
            long stamp = idle;
            old.evaluateJavascript("(()=>{if(window.__aictEdited||document.querySelector('iframe,[contenteditable],input[type=file]')||navigator.mediaSession?.playbackState==='playing')return false;"+
                "return ![...document.querySelectorAll('video,audio')].some(m=>!m.paused||m.srcObject)&&"+
                "![...document.querySelectorAll('input,textarea,option')].some(e=>e.value!==e.defaultValue&&e.tagName!=='OPTION'||e.checked!==e.defaultChecked||e.selected!==e.defaultSelected)})()", value -> {
                probing = false;
                if (!"true".equals(value) || view != old || !windows.contains(this) ||
                    stamp != idle || !eligible() || !Objects.equals(target,address())) return;
                url = target; title = old.getTitle(); x = old.getScrollX(); y = old.getScrollY();
                view = null;
                dispose(old);
                updateTabs();
            });
        }
    }
    private final ArrayList<Tab> windows = new ArrayList<>();
    private Tab record(WebView v) {
        if (v != null) for (Tab t : windows) if (t.view == v) return t;
        return null;
    }
    private static String origin(String url) {
        if (url == null) return null;
        Uri u = Uri.parse(url);
        if (!("https".equals(u.getScheme()) || "http".equals(u.getScheme())) || u.getHost()==null || u.getUserInfo()!=null) return null;
        return u.getScheme()+"://"+u.getEncodedAuthority();
    }
    // Called only by the trusted Rhino host on the UI thread. Never exposed to page JS.
    public String browserTabs() throws JSONException {
        org.json.JSONArray out = new org.json.JSONArray();
        for (Tab t : windows) out.put(new JSONObject().put("tabId",t.id).put("origin",origin(t.address()))
            .put("sleeping",t.view==null).put("shown",t.view==web).put("pinned",t.pinned).put("leased",t.leased()));
        return out.toString();
    }
    public WebView acquireBrowserTab(String site, String id, String token) {
        Tab found = null;
        for (Tab t : windows) if ((id.isEmpty() || id.equals(t.id)) && site.equals(origin(t.address()))) {
            if (found != null) throw new IllegalStateException("Multiple tabs match. Specify tabId.");
            found = t;
        }
        if (found == null) throw new IllegalStateException("No matching tab");
        if (found.leased() && !token.equals(found.lease)) return null;
        found.lease = token;
        found.expires = SystemClock.elapsedRealtime()+25000;
        found.idle = SystemClock.elapsedRealtime();
        WebView v = found.wake();
        return found.restoring || loading.contains(v) || !site.equals(origin(v.getUrl())) ? null : v;
    }
    public void releaseBrowserTab(String token) {
        for (Tab t : windows) if (token.equals(t.lease)) {
            t.lease = null; t.idle = SystemClock.elapsedRealtime();
        }
    }
    private void reclaim(boolean forced) {
        Runtime r = Runtime.getRuntime();
        long percent = (r.totalMemory()-r.freeMemory())*100/r.maxMemory();
        if (forced || percent >= 65) ScriptTasks.reduceCache(forced || percent >= 85 ? 0 : 1024*1024);
        long now = SystemClock.elapsedRealtime();
        for (Tab t : windows) if (forced || now-t.idle >= (percent>=85 ? 0 : percent>=75 ? 15000 : 120000)) t.sleepIfSafe();
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level != TRIM_MEMORY_UI_HIDDEN) reclaim(true);
    }
    private void memoryDialog() {
        Runtime r = Runtime.getRuntime();
        int asleep=0, busy=0;
        for (Tab t : windows) { if (t.view==null) asleep++; if (t.leased()) busy++; }
        new AlertDialog.Builder(this).setTitle("内存管理")
            .setMessage("Java 堆  "+(r.totalMemory()-r.freeMemory())/1048576+" / "+r.maxMemory()/1048576+" MiB\n"+
                "已加载  "+(windows.size()-asleep)+"    休眠  "+asleep+"    Agent 使用中  "+busy+"\n"+
                "任务结果缓存  "+ScriptTasks.cacheBytes()/1024+" KiB")
            .setPositiveButton("释放闲置内存",(d,i)->reclaim(true)).setNegativeButton("关闭",null).show();
    }
    private int memoryTicks;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            status.setText(ConnectionService.status);
            updateConnectionIndicator();
            if (ConnectionService.connected && appliedProxy != ConnectionService.proxyPort && !applyingProxy) applyProxy();
            deliverSharedDraft();
            deliverAssistantSession();
            if (++memoryTicks % 10 == 0) reclaim(false);
            main.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        RenderWatch.install(getApplication());
        NativeRuntime.activity = this;
        readPalette();
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        topBar = new LinearLayout(this); topBar.setGravity(Gravity.CENTER_VERTICAL); topBar.setPadding(dp(8),0,dp(4),0);
        homeChip = new LinearLayout(this); homeChip.setGravity(Gravity.CENTER); homeChip.setPadding(dp(10),0,dp(10),0);
        homeChip.setOnClickListener(v -> openCodex()); homeChip.setContentDescription("Codex，固定标签页");
        homeLabel = text("Codex",14); homeLabel.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); homeChip.addView(homeLabel);
        connectionIcon = new ImageView(this);
        connectionIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams connectionIconParams = new LinearLayout.LayoutParams(dp(6), dp(6));
        connectionIconParams.setMarginStart(dp(5));
        homeChip.addView(connectionIcon, connectionIconParams);
        // The visual pill is 34dp tall; its parent retains a 48dp touch target.
        FrameLayout homeTarget = new FrameLayout(this); homeTarget.setOnClickListener(v -> openCodex());
        homeTarget.setContentDescription("切换到 Codex，长按查看连接状态");
        FrameLayout.LayoutParams chipParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34), Gravity.CENTER);
        homeTarget.addView(homeChip, chipParams);
        topBar.addView(homeTarget, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        View.OnLongClickListener connectionDetails = v -> showConnectionDetails();
        homeChip.setOnLongClickListener(connectionDetails); homeTarget.setOnLongClickListener(connectionDetails);
        title = text("",13); title.setGravity(Gravity.CENTER); title.setPadding(dp(8),0,dp(8),0);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        topBar.addView(title,new LinearLayout.LayoutParams(0,-1,1)); title.setOnLongClickListener(connectionDetails);
        back = iconButton("back","后退",v -> { if(web!=null && web.canGoBack()) web.goBack(); });
        forward = iconButton("forward","前进",v -> { if(web!=null && web.canGoForward()) web.goForward(); });
        reload = iconButton("reload","刷新",v -> { if(web==null)return; if(loading.contains(web)){web.stopLoading();loading.remove(web);updateNavigation();}else web.reload(); });
        reload.setOnLongClickListener(v -> {
            if (web == null) return true;
            web.stopLoading();
            web.clearCache(true);
            web.reload();
            Toast.makeText(this,"已清除网页缓存，正在重新加载",Toast.LENGTH_SHORT).show();
            return true;
        });
        topBar.addView(back,new LinearLayout.LayoutParams(dp(44),dp(48)));
        topBar.addView(forward,new LinearLayout.LayoutParams(dp(44),dp(48)));
        topBar.addView(reload,new LinearLayout.LayoutParams(dp(44),dp(48)));
        root.addView(topBar,new LinearLayout.LayoutParams(-1,dp(48)));
        FrameLayout progressTrack = new FrameLayout(this);
        topDivider = new View(this); progressTrack.addView(topDivider,new FrameLayout.LayoutParams(-1,dp(1),Gravity.BOTTOM));
        progressBar = new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); progressBar.setMax(100);
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        progressTrack.addView(progressBar,new FrameLayout.LayoutParams(-1,-1)); root.addView(progressTrack,new LinearLayout.LayoutParams(-1,dp(2)));
        pages = new FrameLayout(this); root.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
        bottomDivider = new View(this); root.addView(bottomDivider,new LinearLayout.LayoutParams(-1,dp(1)));
        bottomBar = new LinearLayout(this); bottomBar.setGravity(Gravity.CENTER_VERTICAL); bottomBar.setPadding(dp(4),0,dp(4),0);
        quickActions = iconButton("chevron-up", "展开快捷操作", this::showQuickActions);
        bottomBar.addView(quickActions, new LinearLayout.LayoutParams(dp(48), dp(52)));
        tabScroll = new HorizontalScrollView(this); tabScroll.setHorizontalScrollBarEnabled(false); tabScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        tabs = new LinearLayout(this); tabs.setGravity(Gravity.CENTER_VERTICAL); tabs.setPadding(dp(2),0,dp(4),0);
        tabScroll.addView(tabs,new HorizontalScrollView.LayoutParams(-2,-1)); bottomBar.addView(tabScroll,new LinearLayout.LayoutParams(0,-1,1));
        allTabs = iconButton("tab-list", "全部标签页", v -> showAllTabs());
        bottomBar.addView(allTabs, new LinearLayout.LayoutParams(dp(44), dp(52)));
        root.addView(bottomBar,new LinearLayout.LayoutParams(-1,dp(52)));
        setContentView(root); applyPalette();
        home = createWebView(); addTab(home);
        web.loadDataWithBaseURL("https://aict.invalid/", "<meta name='viewport' content='width=device-width,initial-scale=1'><style>:root{color-scheme:light dark}body{margin:0;background:#fafbfc;color:#202124;font:15px system-ui}main{max-width:420px;margin:22vh auto 0;padding:32px}small{color:#356ae6;letter-spacing:3px;font-size:11px;font-weight:600}h1{font-size:30px;font-weight:550;letter-spacing:-1px;margin:14px 0}p{color:#747980;line-height:1.8;font-size:14px}.line{height:3px;width:32px;background:#356ae6;border-radius:3px;margin:24px 0}@media(prefers-color-scheme:dark){body{background:#15171b;color:#e8eaed}p{color:#9aa0aa}small{color:#a7c3ff}}</style><main><h1>AIct</h1><div class='line'></div><p>正在连接，完成后将打开 Codex。</p><p>你可以先从左下角设置中配置权限。<br>长按左上角 Codex 查看连接状态。</p></main>", "text/html", "UTF-8", null);
        startForegroundService(new Intent(this, ConnectionService.class));
        main.post(tick);
        if (!getPreferences(MODE_PRIVATE).getBoolean("onboarded", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("onboarded", true).apply();
            startActivity(new Intent(this, PermissionsActivity.class));
        }
    }

    private WebView createWebView() {
        WebView w = new ContextWebView();
        WebSettings settings = w.getSettings();
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setJavaScriptEnabled(true); settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true); settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false); settings.setAllowContentAccess(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.addJavascriptInterface(new Object() {
            @JavascriptInterface public void request(String json) {
                NativeRuntime.dispatch(MainActivity.this, json, result -> main.post(() -> {
                    if (record(w)==null) return;
                    String js = "window.postMessage({__aictResponse:" + result + "},'*');";
                    w.evaluateJavascript(js, null);
                }));
            }
        }, "AICTNative");
        final boolean contextAtDocumentStart = installDocumentScript(w, "webview-copy-context.js");
        final boolean zoomAtDocumentStart = installDocumentScript(w, "webview-force-zoom.js");
        try {
            String sdk = asset("phone.js");
            Class<?> compat = Class.forName("androidx.webkit.WebViewCompat");
            compat.getMethod("addDocumentStartJavaScript", WebView.class, String.class, Set.class)
                .invoke(null, w, sdk, Collections.singleton("*"));
        } catch (Exception e) { android.util.Log.w("AICT", "Document-start injection unavailable; page-finish fallback enabled", e); }
        w.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view,String url,Bitmap icon) { loading.add(view); updateNavigation(); }
            @Override public void doUpdateVisitedHistory(WebView view, String url, boolean reload) { updateTabs(); }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if ("aict://voice/start".equals(request.getUrl().toString())) {
                    JSONObject cfg = ConnectionService.config;
                    if (request.isForMainFrame() && request.hasGesture() && view == home && web == home
                            && cfg != null && isCodexPage(view.getUrl(), cfg.optString("entryUrl"))) {
                        if (voiceTelecom == null) toggleVoiceCall();
                    }
                    return true;
                }
                String scheme = request.getUrl().getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl())); }
                catch (Exception e) { status.setText(e.toString()); }
                return true;
            }
            @Override public void onPageFinished(WebView view, String url) {
                Tab t = record(view);
                if (t == null) return;
                loading.remove(view);
                view.evaluateJavascript("document.addEventListener('input',()=>window.__aictEdited=true,{capture:true,once:true})",null);
                if (t.restoring) {
                    t.restoring = false;
                    if (Objects.equals(t.url,view.getUrl())) view.scrollTo(t.x,t.y);
                }
                try { view.evaluateJavascript(asset("phone.js"), null); }
                catch (Exception e) { status.setText(e.toString()); }
                if (!contextAtDocumentStart) {
                    try { view.evaluateJavascript(asset("webview-copy-context.js"), null); }
                    catch (IOException e) { android.util.Log.w("AICT", "Copy context script unavailable", e); }
                }
                if (!zoomAtDocumentStart) {
                    try { view.evaluateJavascript(asset("webview-force-zoom.js"), null); }
                    catch (IOException e) { android.util.Log.w("AICT", "Page zoom script unavailable", e); }
                }
                CookieManager.getInstance().flush();
                updateTabs();
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override public void onReceivedTitle(WebView view, String value) { updateTabs(); }
            @Override public void onReceivedIcon(WebView view,Bitmap icon) { updateTabs(); }
            @Override public void onProgressChanged(WebView view, int progress) { if(progress==100)loading.remove(view); updateNavigation(); }
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try { startActivityForResult(params.createIntent(), 901); return true; }
                catch (Exception e) { fileCallback = null; return false; }
            }
            @Override public void onPermissionRequest(PermissionRequest request) {
                main.post(() -> {
                    if(webPermission!=null)webPermission.deny();
                    webPermission=request;
                    ArrayList<String> missing=new ArrayList<>();
                    for (String resource : request.getResources()) {
                        if(PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)&&checkSelfPermission("android.permission.CAMERA")!=PackageManager.PERMISSION_GRANTED)missing.add("android.permission.CAMERA");
                        if(PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)&&checkSelfPermission("android.permission.RECORD_AUDIO")!=PackageManager.PERMISSION_GRANTED)missing.add("android.permission.RECORD_AUDIO");
                    }
                    if(missing.isEmpty())grantWebPermission();else requestPermissions(missing.toArray(new String[0]),903);
                });
            }
            @Override public void onPermissionRequestCanceled(PermissionRequest request){if(webPermission==request)webPermission=null;}
            @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                if(checkSelfPermission("android.permission.ACCESS_FINE_LOCATION")==PackageManager.PERMISSION_GRANTED || checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION")==PackageManager.PERMISSION_GRANTED){callback.invoke(origin,true,false);return;}
                if(locationCallback!=null)locationCallback.invoke(locationOrigin,false,false);
                locationCallback=callback;locationOrigin=origin;
                requestPermissions(new String[]{"android.permission.ACCESS_COARSE_LOCATION","android.permission.ACCESS_FINE_LOCATION"},904);
            }
            @Override public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
                WebView popup = createWebView();
                addTab(popup);
                ((WebView.WebViewTransport) result.obj).setWebView(popup); result.sendToTarget(); return true;
            }
            @Override public void onCloseWindow(WebView window) { closePopup(window); }
        });
        w.setOnLongClickListener(v -> {
            WebView.HitTestResult hit = w.getHitTestResult();
            if(hit.getType()!=WebView.HitTestResult.SRC_ANCHOR_TYPE && hit.getType()!=WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return false;
            Handler handler = new Handler(Looper.getMainLooper()) {
                @Override public void handleMessage(Message msg) {
                    String link = msg.getData().getString("url"); if(link==null) link=hit.getExtra();
                    if(link==null) return; final String url=link;
                    readPageContext(w, url, context -> {
                        if (w == web) showLinkMenu(url, context);
                    });
                }
            };
            w.requestFocusNodeHref(handler.obtainMessage()); return true;
        });
        w.setDownloadListener((url, ua, disposition, mime, length) -> {
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                w.evaluateJavascript("phone.saveUrl("+JSONObject.quote(url)+",{publicDownload:true}).catch(function(e){console.error(e);})",null);
            } else {
                try { JSONObject params=new JSONObject().put("url",url).put("name",URLUtil.guessFileName(url,disposition,mime)).put("publicDownload",true).put("headers",new JSONObject().put("User-Agent",ua));
                    DownloadEngine.start(this,params,result->main.post(()->{
                        if(result.optString("type").equals("event"))return;
                        String message = result.optString("error");
                        if (result.optBoolean("ok")) {
                            File saved = new File(result.optJSONObject("result").optString("path"));
                            message = FileAccess.isPublicDownload(saved)
                                ? "下载完成，已保存到系统「下载」"
                                : "下载完成，可在底部「下载文件」中打开";
                        }
                        Toast.makeText(this,message,Toast.LENGTH_LONG).show();
                    }),java.util.UUID.randomUUID().toString());
                } catch(Exception e){status.setText(e.toString());}
            }
        });
        return w;
    }

    private void openDownloadsPage() {
        JSONObject config = ConnectionService.config;
        if (config == null || appliedProxy == 0) {
            Toast.makeText(this, "请等待 AICT 连接后再打开下载文件", Toast.LENGTH_SHORT).show();
            return;
        }
        String url = URI.create(config.optString("entryUrl"))
            .resolve("/assets/download-manager/index.html").toString();
        if (downloadsPage == null) {
            downloadsPage = createWebView();
            addTab(downloadsPage);
        } else {
            select(downloadsPage);
        }
        if (!url.equals(downloadsPage.getUrl())) downloadsPage.loadUrl(url);
    }

    private void applyProxy() {
        applyingProxy = true;
        final int port = ConnectionService.proxyPort;
        try {
            Class<?> features = Class.forName("androidx.webkit.WebViewFeature");
            if (!(Boolean) features.getMethod("isFeatureSupported", String.class).invoke(null, "PROXY_OVERRIDE")) throw new IllegalStateException("WebView does not support PROXY_OVERRIDE; update Android System WebView");
            Class<?> builderClass = Class.forName("androidx.webkit.ProxyConfig$Builder");
            Object builder = builderClass.getConstructor().newInstance();
            builderClass.getMethod("addProxyRule", String.class).invoke(builder, "http://127.0.0.1:" + port);
            builderClass.getMethod("removeImplicitRules").invoke(builder);
            Object proxyConfig = builderClass.getMethod("build").invoke(builder);
            Class<?> controllerClass = Class.forName("androidx.webkit.ProxyController");
            Object controller = controllerClass.getMethod("getInstance").invoke(null);
            controllerClass.getMethod("setProxyOverride", Class.forName("androidx.webkit.ProxyConfig"), Executor.class, Runnable.class)
                .invoke(controller, proxyConfig, (Executor) main::post, (Runnable) () -> {
                    appliedProxy = port; applyingProxy = false;
                    if (!entryLoaded && ConnectionService.config != null) { entryLoaded=true; home.loadUrl(ConnectionService.config.optString("entryUrl")); }
                });
        } catch (Exception e) {
            applyingProxy = false;
            status.setText("代理初始化失败：" + e.getMessage());
            android.util.Log.e("AICT", "Proxy configuration failed", e);
        }
    }

    private void grantWebPermission(){
        PermissionRequest request=webPermission;webPermission=null;if(request==null)return;
        ArrayList<String> allowed=new ArrayList<>();
        for(String resource:request.getResources()){
            if(PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)&&checkSelfPermission("android.permission.CAMERA")==PackageManager.PERMISSION_GRANTED)allowed.add(resource);
            if(PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)&&checkSelfPermission("android.permission.RECORD_AUDIO")==PackageManager.PERMISSION_GRANTED)allowed.add(resource);
        }
        if(allowed.isEmpty())request.deny();else request.grant(allowed.toArray(new String[0]));
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==903)grantWebPermission();
        if(code==904&&locationCallback!=null){locationCallback.invoke(locationOrigin,checkSelfPermission("android.permission.ACCESS_FINE_LOCATION")==PackageManager.PERMISSION_GRANTED||checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION")==PackageManager.PERMISSION_GRANTED,false);locationCallback=null;}
    }
    private boolean installDocumentScript(WebView view, String name) {
        try {
            Class<?> compat = Class.forName("androidx.webkit.WebViewCompat");
            compat.getMethod("addDocumentStartJavaScript", WebView.class, String.class, Set.class)
                .invoke(null, view, asset(name), Collections.singleton("*"));
            return true;
        } catch (Exception e) {
            android.util.Log.w("AICT", name + " will load after navigation", e);
            return false;
        }
    }

    private String asset(String name) throws IOException {
        try (InputStream input = getAssets().open(name); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        }
    }
    private void dispose(WebView window) {
        pages.removeView(window); loading.remove(window);
        window.removeJavascriptInterface("AICTNative"); window.destroy();
    }
    private void closePopup(WebView v) { closeTab(record(v)); }
    private void closeTab(Tab t) {
        if (t==null || t.view==home || !windows.contains(t)) return;
        if (t.view==downloadsPage) downloadsPage=null;
        int index=windows.indexOf(t); windows.remove(t);
        TabItem item=tabItems.remove(t); if(item!=null)tabs.removeView(item.container);
        boolean current = web==t.view;
        if (t.view!=null) dispose(t.view);
        if(current) select(windows.get(Math.max(0,index-1)).wake()); else updateTabs();
    }
    private void addTab(WebView tab) { windows.add(new Tab(tab)); pages.addView(tab,new FrameLayout.LayoutParams(-1,-1)); select(tab); }
    static void openSharedDraft(Activity sender, String draft) {
        sharedDrafts.addLast(draft);
        sender.startActivity(new Intent(Intent.ACTION_MAIN)
            .setClass(sender, MainActivity.class)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    }

    @Override protected void onResume() {
        super.onResume();
        NativeRuntime.activity = this;
        if (!sharedDrafts.isEmpty()) openCodex();
        deliverSharedDraft();
    }

    static String queueAssistantSession() {
        assistantRequest = java.util.UUID.randomUUID().toString();
        assistantDeadline = SystemClock.elapsedRealtime() + 30000;
        return assistantRequest;
    }

    static void cancelAssistantSession(String request) {
        if (request.equals(assistantRequest)) assistantRequest = null;
    }

    private void deliverAssistantSession() {
        String request = assistantRequest;
        if (request == null || !hasWindowFocus() || checkingAssistant) return;
        if (SystemClock.elapsedRealtime() >= assistantDeadline) {
            cancelAssistantSession(request);
            Toast.makeText(this, "语音助手未能建立新会话，请重试", Toast.LENGTH_LONG).show();
            return;
        }
        if (voiceTelecom != null) voiceTelecom.end();
        JSONObject config = ConnectionService.config;
        if (config == null || home == null || !entryLoaded) return;
        if (web != home || !isCodexPage(home.getUrl(), config.optString("entryUrl"))) {
            openCodex();
            return;
        }
        Uri page = Uri.parse(home.getUrl());
        String origin = page.getScheme() + "://" + page.getEncodedAuthority();
        String path = page.getEncodedPath();
        if (path == null || path.isEmpty()) path = "/";
        checkingAssistant = true;
        home.evaluateJavascript("(location.origin===" + JSONObject.quote(origin)
            + "&&location.pathname===" + JSONObject.quote(path)
            + "&&window.aictVoiceChat?.openAssistantSession?.(" + JSONObject.quote(request) + "))", result -> {
                checkingAssistant = false;
                if (!request.equals(assistantRequest)) return;
                if (JSONObject.quote("ready").equals(result) && hasWindowFocus()) {
                    cancelAssistantSession(request);
                    toggleVoiceCall();
                } else if (("null".equals(result) || "false".equals(result)) && !request.equals(assistantRefreshed)) {
                    assistantRefreshed = request;
                    home.loadUrl(page.buildUpon().appendQueryParameter("aict-assistant", request).build().toString());
                } else if (JSONObject.quote("failed").equals(result)) {
                    cancelAssistantSession(request);
                    Toast.makeText(this, "语音助手未能建立新会话，请重试", Toast.LENGTH_LONG).show();
                }
            });
    }

    private void deliverSharedDraft() {
        JSONObject config = ConnectionService.config;
        String draft = sharedDrafts.peekFirst();
        if (draft == null || !hasWindowFocus() || deliveringSharedDraft || config == null || home == null ||
            !isCodexPage(home.getUrl(), config.optString("entryUrl"))) return;
        // Check the URL inside the evaluated document too, in case navigation raced the Java check.
        Uri current = Uri.parse(home.getUrl());
        String origin = current.getScheme() + "://" + current.getEncodedAuthority();
        String path = current.getEncodedPath();
        if (path == null || path.isEmpty()) path = "/";
        deliveringSharedDraft = true;
        home.evaluateJavascript("(location.origin===" + JSONObject.quote(origin) +
            "&&location.pathname===" + JSONObject.quote(path) +
            "&&window.aictAcceptSharedDraft?.(" + draft + ")===true)", result -> {
                deliveringSharedDraft = false;
                if ("true".equals(result)) sharedDrafts.pollFirst();
            });
    }

    private void toggleVoiceCall() {
        if (legacyAudio != null) {
            closeLegacyAudio();
            home.evaluateJavascript("window.aictVoiceCall?.stop()", null);
            return;
        }
        if (voiceTelecom != null) { voiceTelecom.end(); return; }
        if (home == null) return;
        openCodex();
        JSONObject config = ConnectionService.config;
        if (config == null || !isCodexPage(home.getUrl(), config.optString("entryUrl"))) {
            Toast.makeText(this, "请等待 Codex 连线后再拨打", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 34) {
            voiceTelecom = new VoiceTelecom(this);
            voiceTelecom.connect();
        } else {
            startVoiceMedia(null);
        }
    }

    private void closeLegacyAudio() {
        legacyGeneration++;
        if (legacyAudio != null) legacyAudio.close();
        legacyAudio = null;
    }

    void startVoiceMedia(VoiceTelecom caller) {
        final int generation = caller == null ? ++legacyGeneration : 0;
        String url = home.getUrl();
        JSONObject config = ConnectionService.config;
        if (config == null || !isCodexPage(url, config.optString("entryUrl"))) {
            if (caller != null) caller.end();
            return;
        }
        Uri page = Uri.parse(url);
        String origin = page.getScheme() + "://" + page.getEncodedAuthority();
        String path = page.getEncodedPath();
        if (path == null || path.isEmpty()) path = "/";
        try {
            String script = "(()=>{if(location.origin!==" + JSONObject.quote(origin)
                + "||location.pathname!==" + JSONObject.quote(path)
                + ")return false;const MIC_PROCESSOR=" + JSONObject.quote(asset("voice-mic.js"))
                + ";return (" + asset("voice-call.js") + ");})()";
            home.evaluateJavascript(script, result -> {
                if ("true".equals(result)) {
                    if (caller == null) {
                        if (generation != legacyGeneration) return;
                        legacyAudio = new LegacyVoiceAudio(this);
                        updateLegacySpeaker(false);
                        watchVoiceMedia(null);
                    } else if (voiceTelecom == caller) {
                        caller.publishSpeakerState();
                        watchVoiceMedia(caller);
                    }
                    else if (caller != null) home.evaluateJavascript("window.aictVoiceCall?.stop()", null);
                } else {
                    if (caller != null) caller.end();
                    Toast.makeText(this, "语音需要本机 Codex 对话，请刷新后再试", Toast.LENGTH_LONG).show();
                }
            });
        } catch (IOException e) {
            if (caller != null) caller.end();
            Toast.makeText(this, "语音通话组件加载失败", Toast.LENGTH_LONG).show();
        }
    }

    private void updateLegacySpeaker(boolean toggle) {
        String args = legacyAudio.poll(toggle);
        if (args != null) home.evaluateJavascript("window.aictVoiceCall?.setSpeaker(" + args + ")", null);
    }

    private void watchVoiceMedia(VoiceTelecom caller) {
        final LegacyVoiceAudio route = legacyAudio;
        main.postDelayed(() -> {
            if (voiceTelecom != caller || route != legacyAudio || home == null) return;
            home.evaluateJavascript(
                "window.aictVoiceCall?.active ? (window.aictVoiceCall.takeSpeakerRequest() ? 2 : 1) : 0", result -> {
                    if (voiceTelecom != caller || route != legacyAudio || home == null) return;
                    if ("0".equals(result) || "null".equals(result)) {
                        if (caller == null) closeLegacyAudio(); else caller.end();
                        return;
                    }
                    if (caller == null) updateLegacySpeaker("2".equals(result));
                    else if ("2".equals(result)) caller.toggleSpeaker();
                    watchVoiceMedia(caller);
                });
        }, 350);
    }

    void updateVoiceSpeaker(VoiceTelecom caller, boolean enabled, boolean speaker, String error) {
        if (voiceTelecom != caller || home == null) return;
        home.evaluateJavascript("window.aictVoiceCall?.setSpeaker("
            + enabled + "," + speaker + "," + JSONObject.quote(error) + ")", null);
    }

    void setVoiceMuted(VoiceTelecom caller, boolean muted) {
        if (voiceTelecom == caller && home != null)
            home.evaluateJavascript("window.aictVoiceCall?.mute(" + muted + ")", null);
    }

    void stopVoiceMedia(VoiceTelecom caller) {
        if (voiceTelecom != caller) return;
        voiceTelecom = null;
        if (home != null) home.evaluateJavascript("window.aictVoiceCall?.stop()", null);
    }

    @Override protected void onStop() {
        closeLegacyAudio();
        if (voiceTelecom != null) voiceTelecom.end();
        else if (home != null) home.evaluateJavascript("window.aictVoiceCall?.stop()", null);
        super.onStop();
    }

    private void openCodex() {
        select(home);
        JSONObject config = ConnectionService.config;
        if (!entryLoaded || config == null) return;
        String entryUrl = config.optString("entryUrl");
        if (!entryUrl.isEmpty() && !isCodexPage(home.getUrl(), entryUrl)) home.loadUrl(entryUrl);
    }

    static boolean isCodexPage(String currentUrl, String entryUrl) {
        if (currentUrl == null) return false;
        try {
            URI current = URI.create(currentUrl);
            URI entry = URI.create(entryUrl);
            String scheme = entry.getScheme();
            String host = entry.getHost();
            if (scheme == null || host == null || !scheme.equalsIgnoreCase(current.getScheme()) ||
                !host.equalsIgnoreCase(current.getHost())) return false;
            int defaultPort = "https".equalsIgnoreCase(scheme) ? 443 : 80;
            int currentPort = current.getPort() == -1 ? defaultPort : current.getPort();
            int entryPort = entry.getPort() == -1 ? defaultPort : entry.getPort();
            if (currentPort != entryPort) return false;
            String currentPath = current.getRawPath();
            String entryPath = entry.getRawPath();
            if (currentPath.isEmpty()) currentPath = "/";
            if (entryPath.isEmpty()) entryPath = "/";
            return currentPath.equals(entryPath) ||
                ("/".equals(entryPath) && "/codex".equals(currentPath)) ||
                ("/codex".equals(entryPath) && "/".equals(currentPath));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void select(WebView tab) {
        if(record(tab)==null) return;
        Tab previous=record(web);
        if(previous!=null) previous.idle=SystemClock.elapsedRealtime();
        web=tab;
        for(Tab w:windows) if(w.view!=null) w.view.setVisibility(w.view==tab?View.VISIBLE:View.GONE);
        updateTabs();
        if(tab!=home) tabScroll.post(() -> {
            TabItem item=tabItems.get(record(tab)); if(item==null || web!=tab)return;
            int left=item.container.getLeft()-dp(4),right=item.container.getRight()+dp(4);
            int scroll=tabScroll.getScrollX();
            if(left<scroll)tabScroll.smoothScrollTo(Math.max(0,left),0);
            else if(right>scroll+tabScroll.getWidth())tabScroll.smoothScrollTo(right-tabScroll.getWidth(),0);
        });
    }
    private void showQuickActions(View anchor) {
        android.widget.PopupMenu menu = new android.widget.PopupMenu(this, anchor, Gravity.START);
        menu.getMenu().add("设置").setOnMenuItemClickListener(item -> {
            startActivity(new Intent(this, PermissionsActivity.class));
            return true;
        });
        menu.getMenu().add("下载文件").setOnMenuItemClickListener(item -> { openDownloadsPage(); return true; });
        menu.getMenu().add("AICT 语音通话").setOnMenuItemClickListener(item -> { toggleVoiceCall(); return true; });
        menu.getMenu().add("内存管理").setOnMenuItemClickListener(item->{ memoryDialog(); return true; });
        Tab current=record(web);
        if (current!=null && web!=home) menu.getMenu().add(current.pinned?"取消固定此页":"固定此页，禁止休眠")
            .setOnMenuItemClickListener(item->{current.pinned=!current.pinned;updateTabs();return true;});
        menu.show();
    }

    private void showAllTabs() {
        ArrayList<Tab> openTabs = new ArrayList<>(windows);
        CharSequence[] labels = new CharSequence[openTabs.size()];
        for (int i = 0; i < openTabs.size(); i++) {
            Tab tab = openTabs.get(i);
            labels[i] = tab.view == home ? "Codex" : tab.label();
        }
        android.widget.ArrayAdapter<CharSequence> rows = new android.widget.ArrayAdapter<CharSequence>(
            this, android.R.layout.simple_list_item_single_choice, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView label = (TextView)super.getView(position, convertView, parent);
                label.setSingleLine(false);
                label.setMinHeight(dp(52));
                return label;
            }
        };
        new AlertDialog.Builder(this)
            .setTitle("全部标签页")
            .setSingleChoiceItems(rows, openTabs.indexOf(record(web)), (dialog, position) -> {
                dialog.dismiss();
                Tab tab = openTabs.get(position);
                if (!windows.contains(tab)) return;
                if (tab.view == home) openCodex();
                else select(tab.wake());
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    private String tabTitle(WebView tab) { String value=tab.getTitle(); return value==null || value.trim().isEmpty()?"新标签页":value; }
    private void updateTabs() {
        if(web==null || tabs==null) return;
        title.setText(web==home && !entryLoaded?"工作空间":tabTitle(web));
        homeChip.setBackground(touchBackground(web==home?selected:Color.TRANSPARENT,12));
        homeLabel.setTextColor(web==home?accent:ink); homeChip.setSelected(web==home);
        updateNavigation();
        for(Tab tab:windows) {
            if(tab.view==home) continue;
            TabItem item=tabItems.get(tab);
            if(item==null){item=new TabItem(tab);tabItems.put(tab,item);tabs.addView(item.container);}
            item.label.setText(tab.label()); item.label.setTextColor(tab.view==web?ink:muted);
            item.container.setSelected(tab.view==web); item.container.setContentDescription(tab.label()+(tab.view==web?"，当前标签页":"，点击切换"));
            item.pill.setBackground(touchBackground(tab.view==web?selected:Color.TRANSPARENT,12));
            Bitmap favicon=tab.view==null?null:tab.view.getFavicon(); if(favicon!=null)item.icon.setImageBitmap(favicon);else item.icon.setImageDrawable(new LineIcon("globe",tab.view==web?accent:muted));
            item.close.setImageDrawable(new LineIcon("close",tab.view==web?accent:muted));
            item.close.setContentDescription("关闭 "+tab.label());
        }
    }

    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private void readPageContext(WebView view, String link, ValueCallback<String> callback) {
        String page = view.getUrl();
        view.evaluateJavascript("window[Symbol.for('aict.contextAtSelection')]?.(" +
            JSONObject.quote(link == null ? "" : link) + ")", value -> {
            String context = null;
            if (view == web && Objects.equals(page, view.getUrl()) && value != null) {
                try {
                    Object result = new JSONTokener(value).nextValue();
                    if (result instanceof String) context = (String) result;
                } catch (JSONException ignored) {}
            }
            callback.onReceiveValue(context);
        });
    }

    private void copyPageContext(String context) {
        android.content.ClipboardManager manager = getSystemService(android.content.ClipboardManager.class);
        manager.setPrimaryClip(ClipData.newPlainText("网页上下文", context));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "上下文已复制", Toast.LENGTH_SHORT).show();
    }

    private final class ContextWebView extends WebView {
        private static final int COPY_CONTEXT = 0x41494354;

        ContextWebView() { super(MainActivity.this); }

        @Override public ActionMode startActionMode(ActionMode.Callback callback, int type) {
            if (type != ActionMode.TYPE_FLOATING || getHitTestResult().getType() == HitTestResult.EDIT_TEXT_TYPE)
                return super.startActionMode(callback, type);
            return super.startActionMode(new ActionMode.Callback2() {
                private boolean addCopyContext(Menu menu) {
                    if (menu.findItem(COPY_CONTEXT) != null) return false;
                    menu.add(Menu.NONE, COPY_CONTEXT, Menu.CATEGORY_SECONDARY, "复制上下文")
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                    return true;
                }

                @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                    if (!callback.onCreateActionMode(mode, menu)) return false;
                    addCopyContext(menu);
                    return true;
                }

                @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                    boolean changed = callback.onPrepareActionMode(mode, menu);
                    return addCopyContext(menu) || changed;
                }

                @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                    if (item.getItemId() != COPY_CONTEXT) return callback.onActionItemClicked(mode, item);
                    readPageContext(ContextWebView.this, null, context -> {
                        if (context != null) {
                            copyPageContext(context);
                            mode.finish();
                        } else if (ContextWebView.this == web) {
                            Toast.makeText(MainActivity.this, "无法读取选中的网页上下文", Toast.LENGTH_SHORT).show();
                        }
                    });
                    return true;
                }

                @Override public void onDestroyActionMode(ActionMode mode) {
                    callback.onDestroyActionMode(mode);
                }

                @Override public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
                    if (callback instanceof ActionMode.Callback2)
                        ((ActionMode.Callback2) callback).onGetContentRect(mode, view, outRect);
                    else super.onGetContentRect(mode, view, outRect);
                }
            }, type);
        }
    }

    private void showLinkMenu(String url, String context){
        Dialog dialog=new Dialog(this);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet=new LinearLayout(this);sheet.setOrientation(LinearLayout.VERTICAL);sheet.setPadding(dp(20),dp(12),dp(20),dp(20));
        GradientDrawable background=rounded(surface,0);float radius=dp(20);background.setCornerRadii(new float[]{radius,radius,radius,radius,0,0,0,0});sheet.setBackground(background);
        View handle=new View(this);handle.setBackground(rounded(divider,2));LinearLayout.LayoutParams handleParams=new LinearLayout.LayoutParams(dp(32),dp(4));handleParams.gravity=Gravity.CENTER_HORIZONTAL;handleParams.bottomMargin=dp(20);sheet.addView(handle,handleParams);
        String host=Uri.parse(url).getHost();TextView heading=text(host==null?"链接":host,16);heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));sheet.addView(heading);
        TextView address=text(url,12);address.setTextColor(muted);address.setPadding(0,dp(6),0,dp(18));sheet.addView(address);
        TextView open=text("在新标签页打开",15);open.setGravity(Gravity.CENTER_VERTICAL);open.setPadding(dp(12),0,dp(12),0);open.setTextColor(accent);open.setBackground(touchBackground(selected,12));sheet.addView(open,new LinearLayout.LayoutParams(-1,dp(52)));
        open.setOnClickListener(v->{dialog.dismiss();WebView tab=createWebView();addTab(tab);tab.loadUrl(url);});
        TextView copy=text("复制链接",15);copy.setGravity(Gravity.CENTER_VERTICAL);copy.setPadding(dp(12),0,dp(12),0);copy.setBackground(touchBackground(Color.TRANSPARENT,12));LinearLayout.LayoutParams copyParams=new LinearLayout.LayoutParams(-1,dp(52));copyParams.topMargin=dp(6);sheet.addView(copy,copyParams);
        copy.setOnClickListener(v->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("链接",url));dialog.dismiss();if(Build.VERSION.SDK_INT<33)Toast.makeText(this,"链接已复制",Toast.LENGTH_SHORT).show();});
        if (context != null) {
            TextView copyContext = text("复制上下文", 15);
            copyContext.setGravity(Gravity.CENTER_VERTICAL);
            copyContext.setPadding(dp(12),0,dp(12),0);
            copyContext.setBackground(touchBackground(Color.TRANSPARENT,12));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,dp(52));
            params.topMargin = dp(6);
            sheet.addView(copyContext, params);
            copyContext.setOnClickListener(v -> { copyPageContext(context); dialog.dismiss(); });
        }
        dialog.setContentView(sheet);Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);window.setDimAmount(.28f);window.setGravity(Gravity.BOTTOM);window.setNavigationBarColor(surface);}
        dialog.show();if(window!=null)window.setLayout(-1,-2);
    }
    private TextView text(String value,int size){
        TextView view=new TextView(this);view.setText(value);view.setTextSize(size);view.setTextColor(ink);
        view.setSingleLine(true);view.setEllipsize(android.text.TextUtils.TruncateAt.END);return view;
    }
    private GradientDrawable rounded(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private Drawable touchBackground(int color,int radius){return new RippleDrawable(ColorStateList.valueOf(dark?0x26ffffff:0x18356ae6),rounded(color,radius),rounded(Color.WHITE,radius));}
    private ImageButton iconButton(String kind,String description,View.OnClickListener listener){
        ImageButton b=new ImageButton(this);b.setImageDrawable(new LineIcon(kind,muted));b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackground(touchBackground(Color.TRANSPARENT,12));b.setContentDescription(description);b.setOnClickListener(listener);
        if(Build.VERSION.SDK_INT>=26)b.setTooltipText(description);return b;
    }
    private void readPalette(){
        dark=(getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        surface=dark?0xff191c21:0xfff6f7f9;ink=dark?0xffe8eaed:0xff202124;muted=dark?0xff9aa0aa:0xff747980;
        accent=dark?0xffa7c3ff:0xff356ae6;selected=dark?0xff283750:0xffe8f0fe;divider=dark?0xff2c3037:0xffe5e7eb;
    }
    private void applyPalette(){
        root.setBackgroundColor(surface);topBar.setBackgroundColor(surface);bottomBar.setBackgroundColor(surface);
        title.setTextColor(ink);topDivider.setBackgroundColor(divider);bottomDivider.setBackgroundColor(divider);
        progressBar.setProgressTintList(ColorStateList.valueOf(accent));
        back.setImageDrawable(new LineIcon("back",muted));forward.setImageDrawable(new LineIcon("forward",muted));
        back.setBackground(touchBackground(Color.TRANSPARENT,12));forward.setBackground(touchBackground(Color.TRANSPARENT,12));reload.setBackground(touchBackground(Color.TRANSPARENT,12));
        quickActions.setImageDrawable(new LineIcon("chevron-up", muted));
        quickActions.setBackground(touchBackground(Color.TRANSPARENT, 12));
        allTabs.setImageDrawable(new LineIcon("tab-list", muted));
        allTabs.setBackground(touchBackground(Color.TRANSPARENT, 12));
        for(TabItem item:tabItems.values())item.close.setBackground(touchBackground(Color.TRANSPARENT,12));
        getWindow().setStatusBarColor(surface);getWindow().setNavigationBarColor(surface);
        int flags=getWindow().getDecorView().getSystemUiVisibility();
        if(Build.VERSION.SDK_INT>=23)flags=dark?flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR:flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if(Build.VERSION.SDK_INT>=26)flags=dark?flags & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR:flags | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        updateConnectionIndicator();updateTabs();
    }
    private boolean isLanConnection() {
        return ConnectionService.connected && "lan".equals(ConnectionService.connectionRoute);
    }
    private boolean showConnectionDetails() {
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
            .setTitle("连接状态").setMessage(status.getText()).setPositiveButton("确定", null);
        if (isLanConnection()) {
            dialog.setIcon(new LineIcon("lan", accent));
            dialog.setMessage(ConnectionService.status);
        }
        dialog.show();
        return true;
    }
    private void updateConnectionIndicator() {
        if (connectionIcon == null) return;
        boolean lan = isLanConnection();
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) connectionIcon.getLayoutParams();
        int size = dp(lan ? 22 : 6);
        if (params.width != size) {
            params.width = size;
            params.height = size;
            params.setMarginStart(dp(lan ? 7 : 5));
            connectionIcon.setLayoutParams(params);
        }
        int dotColor = ConnectionService.connected
            ? (dark ? 0xff72d6a3 : 0xff259b66) : (dark ? 0xffe6b86a : 0xffc28a32);
        connectionIcon.setImageDrawable(lan ? new LineIcon("lan", accent)
            : new LineIcon("connection-dot", dotColor));
        homeChip.setContentDescription("Codex，固定标签页，" + ConnectionService.status + "，长按查看详情");
    }
    private void updateNavigation(){
        if(web==null || reload==null)return;
        back.setEnabled(web.canGoBack());forward.setEnabled(web.canGoForward());
        back.setAlpha(back.isEnabled()?1f:.3f);forward.setAlpha(forward.isEnabled()?1f:.3f);
        boolean busy=loading.contains(web);reload.setImageDrawable(new LineIcon(busy?"stop":"reload",muted));reload.setContentDescription(busy?"停止加载":"刷新");
        if(Build.VERSION.SDK_INT>=26)reload.setTooltipText(busy?"停止加载":"刷新");
        progressBar.setProgress(web.getProgress());progressBar.setVisibility(busy?View.VISIBLE:View.INVISIBLE);
    }
    @Override public void onConfigurationChanged(Configuration configuration){super.onConfigurationChanged(configuration);readPalette();applyPalette();}
    private final class TabItem {
        final FrameLayout container;final LinearLayout pill;final TextView label;final ImageView icon;final ImageButton close;
        TabItem(Tab tab){
            container=new FrameLayout(MainActivity.this);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-1);params.rightMargin=dp(4);container.setLayoutParams(params);
            container.setOnClickListener(v->select(tab.wake()));
            pill=new LinearLayout(MainActivity.this);pill.setGravity(Gravity.CENTER_VERTICAL);pill.setPadding(dp(12),0,0,0);
            container.addView(pill,new FrameLayout.LayoutParams(-1,dp(36),Gravity.CENTER));
            pill.setOnClickListener(v->select(tab.wake()));
            icon=new ImageView(MainActivity.this);icon.setScaleType(ImageView.ScaleType.FIT_CENTER);pill.addView(icon,new LinearLayout.LayoutParams(dp(16),dp(16)));
            label=text("",12);label.setMinWidth(dp(36));label.setMaxWidth(dp(132));label.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            LinearLayout.LayoutParams labelParams=new LinearLayout.LayoutParams(-2,-2);labelParams.leftMargin=dp(8);labelParams.rightMargin=dp(40);pill.addView(label,labelParams);
            close=iconButton("close","关闭标签页",v->closeTab(tab));
            // Full-height overlay keeps the close target larger than the visual pill.
            container.addView(close,new FrameLayout.LayoutParams(dp(40),-1,Gravity.RIGHT));
        }
    }
    /** Small consistent vector icons, independent of fonts or platform button styling. */
    private final class LineIcon extends Drawable {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private final String kind;
        LineIcon(String kind,int color){this.kind=kind;paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(kind.equals("lan") ? 2.2f : 1.7f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);}
        @Override public int getIntrinsicWidth(){return dp(20);}@Override public int getIntrinsicHeight(){return dp(20);}
        private void line(Canvas c,float x,float y,float xx,float yy){c.drawLine(x,y,xx,yy,paint);}
        @Override public void draw(Canvas c){
            Rect b=getBounds();c.save();c.translate(b.left,b.top);c.scale(b.width()/24f,b.height()/24f);
            if(kind.equals("back")||kind.equals("forward")){if(kind.equals("forward")){c.translate(24,0);c.scale(-1,1);}line(c,14.5f,5,7.5f,12);line(c,7.5f,12,14.5f,19);}
            else if(kind.equals("chevron-up")){line(c,6,15,12,9);line(c,12,9,18,15);}
            else if(kind.equals("tab-list")){
                c.drawRoundRect(4,8,16,20,2,2,paint);
                Path outline = new Path();
                outline.moveTo(8,5); outline.quadTo(8,4,10,4);
                outline.lineTo(18,4); outline.quadTo(20,4,20,6);
                outline.lineTo(20,16); outline.quadTo(20,17,19,17);
                c.drawPath(outline,paint);
            }
            else if(kind.equals("close")){line(c,8,8,16,16);line(c,16,8,8,16);}
            else if(kind.equals("stop")){c.drawRoundRect(6,6,18,18,2,2,paint);}
            else if(kind.equals("reload")){c.drawArc(4.5f,4.5f,19.5f,19.5f,42,290,false,paint);line(c,19.5f,4,19.5f,9);line(c,19.5f,9,14.5f,9);}
            else if (kind.equals("downloads")) {
                line(c, 12, 4, 12, 15);
                line(c, 8, 11, 12, 15);
                line(c, 12, 15, 16, 11);
                c.drawRoundRect(4, 17, 20, 21, 1, 1, paint);
            }
            else if(kind.equals("globe")){c.drawCircle(12,12,8,paint);c.drawOval(8,4,16,20,paint);line(c,4,12,20,12);}
            else if(kind.equals("connection-dot")){
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 12, paint);
            }
            else if(kind.equals("lan")){
                line(c, 12, 9, 12, 12.5f);
                line(c, 5.5f, 12.5f, 18.5f, 12.5f);
                line(c, 5.5f, 12.5f, 5.5f, 16);
                line(c, 18.5f, 12.5f, 18.5f, 16);
                paint.setStyle(Paint.Style.FILL);
                c.drawRoundRect(8.5f, 3.5f, 15.5f, 9.5f, 1.5f, 1.5f, paint);
                c.drawRoundRect(2, 15.5f, 9, 21.5f, 1.5f, 1.5f, paint);
                c.drawRoundRect(15, 15.5f, 22, 21.5f, 1.5f, 1.5f, paint);
                paint.setStyle(Paint.Style.STROKE);
            }
            else if(kind.equals("phone")){
                Path p = new Path();
                p.moveTo(4,5); p.lineTo(7,3); p.lineTo(11,8); p.lineTo(8,11);
                p.quadTo(10,15,14,17); p.lineTo(17,14); p.lineTo(22,18);
                p.lineTo(20,21); p.cubicTo(17,24,10,20,6,15); p.quadTo(1,8,4,5);
                p.close(); c.drawPath(p,paint);
            }
            else if(kind.equals("settings")){
                c.drawCircle(12,12,3,paint);Path p=new Path();
                for(int i=0;i<48;i++){double a=i*Math.PI/24;float r=(i%6==0||i%6==5)?8.1f:9.7f;float x=12+(float)Math.cos(a)*r,y=12+(float)Math.sin(a)*r;if(i==0)p.moveTo(x,y);else p.lineTo(x,y);}p.close();c.drawPath(p,paint);
            }
            c.restore();
        }
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);invalidateSelf();}
        @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 901 && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data)); fileCallback = null;
        }
    }
    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else if (web != home) closePopup(web); else super.onBackPressed();
    }
    @Override protected void onDestroy() {
        main.removeCallbacks(tick);
        if (NativeRuntime.activity == this) NativeRuntime.activity = null;
        if (webPermission != null) webPermission.deny();
        if (locationCallback != null) locationCallback.invoke(locationOrigin,false,false);
        if (fileCallback != null) fileCallback.onReceiveValue(null);
        for (Tab t : windows) if(t.view!=null) dispose(t.view);
        deliveringSharedDraft = false;
        windows.clear(); super.onDestroy();
    }
}
