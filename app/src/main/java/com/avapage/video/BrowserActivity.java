package com.avapage.video;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.widget.*;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.ArrayList;
import java.util.HashMap;
import android.webkit.CookieManager;

/** Browsing is optional. Only HTTP(S) media URLs observed in this WebView are offered. */
public class BrowserActivity extends Activity {
    private WebView web;
    private EditText address;
    private Button media, shield, siteShield;
    private volatile boolean adBlock = true;
    private volatile boolean siteAllowed = false;
    private String currentHost;
    private volatile String activePage;
    private final android.util.LruCache<String,android.graphics.Bitmap> playerFrames=new android.util.LruCache<>(64);
    private final android.util.LruCache<String,String> playerPosters=new android.util.LruCache<>(128);
    private String diagnostic="Aguardando reprodução";
    private final HashMap<String,String> pages=new HashMap<>();
    private final HashMap<String,PageInfo> pageInfo=new HashMap<>();
    private static class PageInfo { String title,poster; int height; }
    private final android.os.Handler timer=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){if(!isFinishing()&&!isDestroyed()){collectPage(null);timer.postDelayed(this,1500);}}};
    private final java.util.concurrent.ExecutorService probes=java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.LinkedHashMap<String,Clip> clips=new java.util.LinkedHashMap<>();
    private static class Clip { String url,ref,key,title; int height; android.graphics.Bitmap thumb; }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density); }
    private static final String[] AD_HOSTS = {"doubleclick.net","googlesyndication.com","googleadservices.com","adservice.google.com","popads.net","popcash.net","propellerads.com","onclicka.com","adsterra.com","exoclick.com","exosrv.com","trafficjunky.net","juicyads.com"};
    private final LinkedHashSet<String> adHosts=new LinkedHashSet<>();
    private final LinkedHashSet<String> links = new LinkedHashSet<>();
    private final HashMap<String,String> referers = new HashMap<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        java.util.Collections.addAll(adHosts,AD_HOSTS);
        try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.InputStreamReader(getAssets().open("ad_hosts.txt"),java.nio.charset.StandardCharsets.UTF_8))) {
            String line; while((line=reader.readLine())!=null) {
                line=line.trim().toLowerCase(Locale.ROOT);
                if(!line.isEmpty() && !line.startsWith("#") && line.matches("[a-z0-9.-]+")) adHosts.add(line);
            }
        } catch(java.io.IOException ignored) { }
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Color.rgb(13,17,31));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout bar=new LinearLayout(this); root.addView(bar);
        address=new EditText(this); address.setSingleLine(); address.setTextColor(Color.WHITE); address.setHintTextColor(Color.LTGRAY); address.setHint("https://example.com");
        bar.addView(address,new LinearLayout.LayoutParams(0,-2,1));
        Button go=new Button(this); go.setText(getString(R.string.ui_057)); bar.addView(go);
        adBlock=getSharedPreferences("browser",MODE_PRIVATE).getBoolean("ad_block",true);
        shield=new Button(this); shield.setText(adBlock?getString(R.string.ui_058):getString(R.string.ui_059)); root.addView(shield);
        shield.setOnClickListener(v -> {
            adBlock=!adBlock; getSharedPreferences("browser",MODE_PRIVATE).edit().putBoolean("ad_block",adBlock).apply();
            shield.setText(adBlock?getString(R.string.ui_058):getString(R.string.ui_059));
            updateBrowserProtection();
            if(web.getUrl()!=null) web.reload();
        });
        siteShield=new Button(this); siteShield.setText(getString(R.string.ui_060)); siteShield.setEnabled(false); root.addView(siteShield);
        siteShield.setOnClickListener(v -> {
            if(currentHost==null) return;
            siteAllowed=!siteAllowed;
            getSharedPreferences("browser",MODE_PRIVATE).edit().putBoolean("allow_site:"+currentHost,siteAllowed).apply();
            updateBrowserProtection();
            if(web.getUrl()!=null) web.reload();
        });
        TextView hint=new TextView(this); hint.setTextColor(Color.LTGRAY); hint.setPadding(16,8,16,8); hint.setText(getString(R.string.ui_062)); root.addView(hint);
        web=new WebView(this); root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        media=new Button(this); media.setText(getString(R.string.ui_063)); root.addView(media); Button diag=new Button(this);diag.setText("Diagnóstico dos players");root.addView(diag);diag.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Diagnóstico local").setMessage(diagnostic).setPositiveButton("OK",null).show()); setContentView(root);
        web.getSettings().setJavaScriptEnabled(true); web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setSupportMultipleWindows(adBlock); web.getSettings().setJavaScriptCanOpenWindowsAutomatically(!adBlock);
        web.getSettings().setAllowFileAccess(false); web.getSettings().setAllowContentAccess(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view,String url,android.graphics.Bitmap icon) {
                activePage=url; address.setText(url); String host=Uri.parse(url).getHost();
                currentHost=host==null?null:host.toLowerCase(Locale.ROOT);
                siteAllowed=currentHost!=null && getSharedPreferences("browser",MODE_PRIVATE).getBoolean("allow_site:"+currentHost,false);
                updateBrowserProtection();
                
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest req) {
                String s=req.getUrl().getScheme();
                return !("https".equalsIgnoreCase(s) || "http".equalsIgnoreCase(s)) || isBlockedAd(req.getUrl());
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest req) {
                if(isBlockedAd(req.getUrl())) return new WebResourceResponse("text/plain","UTF-8",new java.io.ByteArrayInputStream(new byte[0]));
                observe(req.getUrl(), req.getRequestHeaders().get("Referer")); return super.shouldInterceptRequest(view,req);
            }
        });
        web.setDownloadListener((url,userAgent,contentDisposition,mime,contentLength) -> {
            Uri u=Uri.parse(url); String m=mime==null?"":mime.toLowerCase(Locale.ROOT);
            if(m.startsWith("video/") || m.contains("mpegurl") || m.contains("dash+xml")) addCandidate(u,null); else observe(u,null);
        });
        go.setOnClickListener(v -> open(address.getText().toString().trim()));
        media.setOnClickListener(v -> scanPage());
        timer.post(refresh);
        String initial=getIntent().getStringExtra("url"); if(initial!=null) open(initial);
    }
    private void updateBrowserProtection() {
        boolean enabled=adBlock && !siteAllowed;
        siteShield.setEnabled(currentHost!=null && adBlock);
        siteShield.setText(siteAllowed?getString(R.string.ui_061):getString(R.string.ui_060));
        web.getSettings().setSupportMultipleWindows(enabled);
        web.getSettings().setJavaScriptCanOpenWindowsAutomatically(!enabled);
    }
    private boolean isBlockedAd(Uri uri) {
        if(!adBlock || siteAllowed || uri==null || uri.getHost()==null) return false;
        String host=uri.getHost().toLowerCase(Locale.ROOT);
        for(String domain:adHosts) if(host.equals(domain) || host.endsWith("."+domain)) return true;
        return false;
    }
    private void open(String value) {
        if(!value.contains("://")) value="https://"+value;
        Uri uri=Uri.parse(value); String scheme=uri.getScheme();
        if(uri.getHost()==null || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) { address.setError(getString(R.string.ui_065)); return; }
         web.loadUrl(uri.toString());
    }
    private void observe(Uri uri, String referer) {
        if(uri==null || uri.getScheme()==null || !(uri.getScheme().equalsIgnoreCase("https") || uri.getScheme().equalsIgnoreCase("http"))) return;
        String path=uri.getPath(); if(path==null) return;
        String p=path.toLowerCase(Locale.ROOT);
        if(!(p.endsWith(".mp4") || p.endsWith(".webm") || p.endsWith(".mov") || p.endsWith(".m4v") || p.endsWith(".m3u8") || p.endsWith(".mpd") || p.endsWith(".flv") || p.endsWith(".mkv"))) return;
        addCandidate(uri,referer);
    }
    private void addCandidate(Uri uri, String referer) {
        if(uri==null || uri.getScheme()==null || !(uri.getScheme().equalsIgnoreCase("https") || uri.getScheme().equalsIgnoreCase("http"))) return;
        int count; synchronized(links) { links.add(uri.toString()); if(activePage!=null)pages.putIfAbsent(uri.toString(),activePage); if(referer!=null && !referer.isEmpty()) referers.put(uri.toString(),referer); count=links.size(); }
        runOnUiThread(() -> media.setText(getString(R.string.ui_064)+count));
    }
    private void scanPage(){collectPage(this::showMedia);}
    private void collectPage(Runnable done){
        String page=web.getUrl(); if(page==null){if(done!=null)done.run();return;}
        String js="(function(){let a=[],v=document.querySelector('video'),m=k=>document.querySelector('meta[property=\\\"'+k+'\\\"]')?.content||'',t=m('og:title')||document.title,p=v?.poster||m('og:image'),h=v?.videoHeight||0;function add(u){if(typeof u==='string'&&/^https?:/i.test(u))a.push(u)};document.querySelectorAll('video,video source').forEach(e=>{add(e.currentSrc);add(e.src)});try{if(typeof jwplayer==='function'){let x=jwplayer().getPlaylistItem();if(x){t=x.title||t;p=x.image||p;add(x.file);(x.sources||[]).forEach(s=>add(s.file))}}}catch(e){};try{if(p)p=new URL(p,location.href).href}catch(e){};return JSON.stringify({title:t,poster:p,height:h,urls:a})})()";
        web.evaluateJavascript("(function(){if(!window.__jnaDiag){let seen=new WeakSet(),n=0;window.__jnaDiag={count:()=>n};document.addEventListener(\"playing\",e=>{if(e.target.tagName===\"VIDEO\"&&!seen.has(e.target)){seen.add(e.target);n++}},true)}let v=[...document.querySelectorAll(\"video\")];return JSON.stringify({players:v.length,played:window.__jnaDiag.count(),active:v.filter(x=>!x.paused).length,posters:v.filter(x=>!!x.poster).length,dimensions:v.filter(x=>x.videoHeight>0).length})})()",r->{try{org.json.JSONObject d=new org.json.JSONObject((String)new org.json.JSONTokener(r).nextValue());diagnostic="Players: "+d.optInt("players")+"\nReproduzidos: "+d.optInt("played")+"\nAtivos: "+d.optInt("active")+"\nCom thumbnail: "+d.optInt("posters")+"\nCom resolução: "+d.optInt("dimensions");}catch(Exception ignored){}});
        web.evaluateJavascript("(function(){let out=[];for(let v of document.querySelectorAll('video')){let urls=[v.currentSrc,v.src,...Array.from(v.querySelectorAll('source'),s=>s.src)].filter(u=>/^https?:/i.test(u));if(!urls.length)continue;let frame='';if(v.readyState>=2&&v.videoWidth&&v.currentTime>0){try{let c=document.createElement('canvas');c.width=320;c.height=Math.max(1,Math.round(320*v.videoHeight/v.videoWidth));c.getContext('2d').drawImage(v,0,0,c.width,c.height);frame=c.toDataURL('image/jpeg',0.75).split(',')[1]||''}catch(e){}}out.push({urls,frame,poster:v.poster||''})}return JSON.stringify(out)})()",r->{try{org.json.JSONArray a=new org.json.JSONArray((String)new org.json.JSONTokener(r).nextValue());for(int i=0;i<a.length();i++){org.json.JSONObject o=a.getJSONObject(i);String frame=o.optString("frame"),poster=o.optString("poster");android.graphics.Bitmap b=null;if(!frame.isEmpty()&&frame.length()<1000000){byte[] bytes=android.util.Base64.decode(frame,android.util.Base64.DEFAULT);b=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);}org.json.JSONArray urls=o.getJSONArray("urls");for(int j=0;j<urls.length();j++){String u=urls.getString(j);if(b!=null)playerFrames.put(canonical(u),b);if(poster.startsWith("https://")||poster.startsWith("http://"))playerPosters.put(canonical(u),poster);}}}catch(Exception ignored){}});
        web.evaluateJavascript(js,result->{
            try{Object raw=new org.json.JSONTokener(result).nextValue();if(raw instanceof String){org.json.JSONObject o=new org.json.JSONObject((String)raw);PageInfo pi=new PageInfo();pi.title=o.optString("title");pi.poster=o.optString("poster");pi.height=o.optInt("height");synchronized(links){pageInfo.put(page,pi);}org.json.JSONArray a=o.optJSONArray("urls");if(a!=null)for(int i=0;i<a.length();i++)addCandidate(Uri.parse(a.optString(i)),page);}}catch(Exception ignored){}
            if(done!=null)done.run();
        });
    }
    private void showMedia() {
        ArrayList<String> results; synchronized(links) { results=new ArrayList<>(links); }
        if(results.isEmpty()){Toast.makeText(this,"Nenhum vídeo detectado",Toast.LENGTH_SHORT).show();return;}
        String agent=web.getSettings().getUserAgentString(), page=web.getUrl();
        android.app.ProgressDialog progress=new android.app.ProgressDialog(this);
        progress.setMessage("Verificando resolução e miniaturas…"); progress.setCancelable(true); progress.show();
        probes.execute(()->{
            java.util.LinkedHashMap<String,Clip> found=new java.util.LinkedHashMap<>();
            for(String url:results){
                if(isFinishing())break;
                String ref; synchronized(links){ref=referers.get(url);}
                if(ref==null)ref=page;
                java.util.HashMap<String,String> headers=new java.util.HashMap<>();
                headers.put("User-Agent",agent); if(ref!=null)headers.put("Referer",ref);
                String cookie=CookieManager.getInstance().getCookie(url); if(cookie!=null)headers.put("Cookie",cookie);
                String path=Uri.parse(url).getPath(); if(path==null)continue;
                if(path.toLowerCase(Locale.ROOT).endsWith(".m3u8")){
                    try {
                        java.net.HttpURLConnection conn=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
                        conn.setConnectTimeout(7000);conn.setReadTimeout(7000);
                        for(java.util.Map.Entry<String,String> h:headers.entrySet())conn.setRequestProperty(h.getKey(),h.getValue());
                        try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream()))){
                            String line; int height=0; String best=null;int bestHeight=0;
                            for(int count=0;count<3000&&(line=reader.readLine())!=null;count++){
                                if(line.startsWith("#EXT-X-STREAM-INF:")){
                                    java.util.regex.Matcher m=java.util.regex.Pattern.compile("RESOLUTION=([0-9]+)x([0-9]+)").matcher(line);
                                    height=m.find()?Integer.parseInt(m.group(2)):0;
                                }else if(!line.startsWith("#")&&!line.trim().isEmpty()){
                                    if((height==720||height==1080)&&height>bestHeight){best=new java.net.URL(new java.net.URL(url),line.trim()).toString();bestHeight=height;}
                                    height=0;
                                }
                            }
                            if(best!=null){Clip c=probeClip(best,ref,headers,bestHeight);if(c!=null){decorate(c,url,agent);putBest(found,c);}continue;}
                        }finally{conn.disconnect();}
                    }catch(Exception ignored){}
                }
                Clip c=probeClip(url,ref,headers,0);if(c!=null){decorate(c,url,agent);putBest(found,c);}
            }
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;boolean visible=progress.isShowing();progress.dismiss();if(visible){ArrayList<Clip> sorted=new ArrayList<>(found.values());sorted.sort((a,b)->Integer.compare(b.height,a.height));renderClips(sorted,agent);}});
        });
    }
    private void decorate(Clip c,String original,String agent){
        String page;PageInfo pi;synchronized(links){page=pages.get(original);pi=pageInfo.get(page);}
        c.key=canonical(original);
        if(c.height==0){java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?i)(?<![0-9])(2160|1440|1080|720|480|360)p?(?![0-9])").matcher(original);if(m.find())c.height=Integer.parseInt(m.group(1));}
        android.graphics.Bitmap frame=playerFrames.get(c.key);if(frame!=null){c.thumb=frame;return;}
        String poster=playerPosters.get(c.key);
        if(c.thumb!=null)return;
        if(poster!=null){
            java.net.HttpURLConnection conn=null;
            try{conn=(java.net.HttpURLConnection)new java.net.URL(poster).openConnection();conn.setConnectTimeout(3500);conn.setReadTimeout(3500);conn.setRequestProperty("User-Agent",agent);if(page!=null)conn.setRequestProperty("Referer",page);String cookie=CookieManager.getInstance().getCookie(poster);if(cookie!=null)conn.setRequestProperty("Cookie",cookie);try(java.io.InputStream in=conn.getInputStream()){android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();opts.inSampleSize=2;android.graphics.Bitmap b=android.graphics.BitmapFactory.decodeStream(in,null,opts);if(b!=null)c.thumb=b;}}catch(Exception ignored){}finally{if(conn!=null)conn.disconnect();}
        }
    }
    private String canonical(String url){
        Uri u=Uri.parse(url);String path=u.getEncodedPath();
        return u.getScheme()+"://"+u.getAuthority()+(path==null?"":path.replaceAll("(?i)(?<![0-9])(?:720|1080)p?(?![0-9])","QUALITY"))+(u.getEncodedQuery()==null?"":"?"+u.getEncodedQuery());
    }
    private void putBest(java.util.Map<String,Clip> found,Clip c){
        Clip old=found.get(c.key);if(old==null||c.height>old.height){if(old!=null&&c.thumb==null)c.thumb=old.thumb;found.put(c.key,c);}else if(old.thumb==null)old.thumb=c.thumb;
    }
    private Clip probeClip(String url,String ref,java.util.Map<String,String> headers,int knownHeight){
        android.media.MediaMetadataRetriever mm=new android.media.MediaMetadataRetriever();
        Clip c=new Clip();c.url=url;c.ref=ref;c.key=canonical(url);c.height=knownHeight;
        try{
            mm.setDataSource(url,headers);
            String h=mm.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if(h!=null && knownHeight==0)c.height=Integer.parseInt(h);
            
            c.title=mm.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE);
            c.thumb=mm.getScaledFrameAtTime(1000000,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,240,135);
        }catch(Exception ignored){}finally{try{mm.release();}catch(Exception ignored){}}
        return c;
    }
    private void renderClips(ArrayList<Clip> results,String agent){
        if(results.isEmpty()){Toast.makeText(this,"Nenhum vídeo 720p ou 1080p confirmado",Toast.LENGTH_LONG).show();return;}
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(16),dp(8),dp(16),dp(8));
        CheckBox all=new CheckBox(this);all.setText("Selecionar todos");all.setChecked(true);root.addView(all);
        ScrollView scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,dp(360)));
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);
        ArrayList<CheckBox> checks=new ArrayList<>();
        for(int n=0;n<results.size();n++){
            Clip c=results.get(n);LinearLayout row=new LinearLayout(this);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(dp(10),dp(10),dp(10),dp(10));
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(Color.rgb(32,39,54));bg.setCornerRadius(dp(12));row.setBackground(bg);
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.bottomMargin=dp(8);list.addView(row,rp);
            ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);if(c.thumb!=null)image.setImageBitmap(c.thumb);else image.setImageResource(android.R.drawable.ic_media_play);row.addView(image,new LinearLayout.LayoutParams(dp(140),dp(90)));
            LinearLayout info=new LinearLayout(this);info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(10),0,0,0);row.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView title=new TextView(this);title.setText(c.title==null||c.title.isEmpty()?"Vídeo "+(n+1):c.title);title.setTextColor(Color.WHITE);title.setTextSize(16);title.setMaxLines(2);info.addView(title);
            TextView quality=new TextView(this);quality.setText(c.height>0?c.height+"p"+(c.height>=1080?" • Full HD":c.height>=720?" • HD":""):"Resolução não identificada");quality.setTextColor(Color.rgb(100,220,160));info.addView(quality);
            CheckBox check=new CheckBox(this);check.setChecked(true);row.addView(check);checks.add(check);row.setOnClickListener(v->check.setChecked(!check.isChecked()));
        }
        all.setOnClickListener(v->{for(CheckBox c:checks)c.setChecked(all.isChecked());});
        new AlertDialog.Builder(this).setTitle("Vídeos capturados • "+results.size()).setView(root).setPositiveButton("Baixar selecionados",(d,w)->{
            ArrayList<String> urls=new ArrayList<>(),refs=new ArrayList<>();
            for(int n=0;n<results.size();n++)if(checks.get(n).isChecked()){urls.add(results.get(n).url);refs.add(results.get(n).ref);}
            if(urls.isEmpty())return;
            Intent i=new Intent();i.putStringArrayListExtra("batch_urls",urls);i.putStringArrayListExtra("batch_refs",refs);i.putExtra("media_user_agent",agent);setResult(RESULT_OK,i);finish();
        }).setNegativeButton("Cancelar",null).show();
    }
    @Override public void onBackPressed() { if(web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onDestroy() { timer.removeCallbacks(refresh); probes.shutdownNow(); web.destroy(); super.onDestroy(); }
}
