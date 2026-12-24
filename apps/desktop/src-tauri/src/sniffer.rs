use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::Duration;

use anyhow::{anyhow, Context, Result};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindowBuilder};
use tokio::sync::{oneshot, Mutex};

static NEXT_SESSION_ID: AtomicU64 = AtomicU64::new(1);

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SniffResult {
    pub url: String,
    pub headers: HashMap<String, String>,
}

pub struct SnifferState {
    pending: Mutex<HashMap<String, oneshot::Sender<SniffResult>>>,
}

impl Default for SnifferState {
    fn default() -> Self {
        Self::new()
    }
}

impl SnifferState {
    pub fn new() -> Self {
        Self {
            pending: Mutex::new(HashMap::new()),
        }
    }

    pub async fn complete(
        &self,
        session_id: &str,
        url: String,
        referer: Option<String>,
        user_agent: Option<String>,
    ) {
        let tx = self.pending.lock().await.remove(session_id);
        if let Some(tx) = tx {
            let mut headers = HashMap::new();
            if let Some(referer) = referer.filter(|v| !v.trim().is_empty()) {
                headers.insert("Referer".to_string(), referer);
            }
            if let Some(user_agent) = user_agent.filter(|v| !v.trim().is_empty()) {
                headers.insert("User-Agent".to_string(), user_agent);
            }
            let _ = tx.send(SniffResult { url, headers });
        }
    }

    pub async fn sniff_media_url(
        &self,
        app: &AppHandle,
        logs: &solis_core::AppLogBuffer,
        relay: &solis_core::RelayServer,
        target_url: &str,
        timeout_secs: u64,
    ) -> Result<SniffResult> {
        let parsed = tauri::Url::parse(target_url)
            .with_context(|| format!("invalid target url for sniffer: {target_url}"))?;

        let seq = NEXT_SESSION_ID.fetch_add(1, Ordering::Relaxed);
        let session_id = format!("sniff-{}-{}", chrono::Utc::now().timestamp_millis(), seq);
        let label = format!("sniffer-{session_id}");

        let (tx, mut ipc_rx) = oneshot::channel::<SniffResult>();
        self.pending.lock().await.insert(session_id.clone(), tx);
        let mut http_rx = relay.register_sniff_session(session_id.clone()).await;

        let callback_base = format!("{}/__sniff_cb", relay.base_url());
        let script = match build_sniffer_script(&session_id, &callback_base) {
            Ok(script) => script,
            Err(err) => {
                self.pending.lock().await.remove(&session_id);
                relay.cancel_sniff_session(&session_id).await;
                return Err(err);
            }
        };

        logs.push(
            "info",
            "sniffer",
            format!("start hidden webview sniffer for {target_url} (session={session_id})"),
        );

        let win = match WebviewWindowBuilder::new(app, &label, WebviewUrl::External(parsed))
            .visible(false)
            .inner_size(1280.0, 720.0)
            .initialization_script_for_all_frames(&script)
            .build()
        {
            Ok(win) => win,
            Err(err) => {
                self.pending.lock().await.remove(&session_id);
                relay.cancel_sniff_session(&session_id).await;
                logs.push(
                    "error",
                    "sniffer",
                    format!("failed to build hidden sniffer webview: {err}"),
                );
                return Err(anyhow!("failed to build hidden sniffer webview: {err}"));
            }
        };

        let wait_result = tokio::time::timeout(
            Duration::from_secs(timeout_secs.clamp(4, 25)),
            async {
                tokio::select! {
                    res = &mut http_rx => {
                        res.map(|payload| {
                            let mut headers = HashMap::new();
                            if let Some(referer) = payload.referer {
                                headers.insert("Referer".to_string(), referer);
                            }
                            if let Some(ua) = payload.user_agent {
                                headers.insert("User-Agent".to_string(), ua);
                            }
                            SniffResult { url: payload.url, headers }
                        })
                    }
                    res = &mut ipc_rx => res,
                }
            },
        )
        .await;

        self.pending.lock().await.remove(&session_id);
        relay.cancel_sniff_session(&session_id).await;
        let _ = win.close();

        match wait_result {
            Ok(Ok(result)) => {
                logs.push(
                    "info",
                    "sniffer",
                    format!("sniffed media url (session={session_id}): {}", result.url),
                );
                Ok(result)
            }
            Ok(Err(_)) => {
                logs.push(
                    "warn",
                    "sniffer",
                    format!("sniffer channel closed before result (session={session_id})"),
                );
                Err(anyhow!("sniffer channel closed before receiving media url"))
            }
            Err(_) => {
                logs.push(
                    "warn",
                    "sniffer",
                    format!("sniffer timed out (session={session_id})"),
                );
                Err(anyhow!("webview sniffer timed out for {target_url}"))
            }
        }
    }
}

fn build_sniffer_script(session_id: &str, callback_base: &str) -> Result<String> {
    let session_json = serde_json::to_string(session_id)?;
    let cb_json = serde_json::to_string(callback_base)?;
    Ok(format!(
        r#"(function() {{
  if (window.__solisSnifferInstalled) return;
  window.__solisSnifferInstalled = true;

  const SESSION_ID = {session_json};
  const CALLBACK_BASE = {cb_json};
  const MEDIA_PATH_RE = /\.(m3u8|mp4|flv|mpd|mkv)$/i;
  const MEDIA_HINT_RE = /\/(hls|m3u8|liveplay|livestream)\b/i;
  const MEDIA_QUERY_RE = /[?&](type=m3u8|mime=video|format=m3u8|format=flv)(?:&|$)/i;
  const IGNORE_PATH_RE = /\.(js|css|png|jpg|jpeg|gif|webp|svg|ico|woff2?|ttf|json|html?|shtml|php|asp|aspx|jsp)$/i;
  const IGNORE_HOST_RE = /doubleclick|googlesyndication|cnzz|hm\.baidu/i;
  let reported = false;

  function normalizeMediaUrl(raw) {{
    if (typeof raw !== 'string') return null;
    const trimmed = raw.trim();
    if (!trimmed || trimmed.startsWith('blob:') || trimmed.startsWith('data:')) {{
      return null;
    }}
    try {{
      const u = new URL(trimmed, location.href);
      const pathname = u.pathname || '';
      const search = u.search || '';
      if (IGNORE_HOST_RE.test(u.hostname || '')) return null;
      // Reject parser wrapper pages (e.g. index.php?url=http://.../1.m3u8)
      if (/[?&](url|v|play|src)=https?(%3a|:)/i.test(search)) return null;
      if (IGNORE_PATH_RE.test(pathname)) return null;
      if (MEDIA_PATH_RE.test(pathname) || MEDIA_HINT_RE.test(pathname) || MEDIA_QUERY_RE.test(search)) {{
        return u.href;
      }}
    }} catch (_) {{}}
    return null;
  }}

  function report(raw) {{
    if (reported) return;
    const mediaUrl = normalizeMediaUrl(raw);
    if (!mediaUrl) return;
    reported = true;
    const ref = document.referrer || location.href;
    const ua = navigator.userAgent;
    try {{
      const qs = '?sid=' + encodeURIComponent(SESSION_ID)
        + '&url=' + encodeURIComponent(mediaUrl)
        + '&ref=' + encodeURIComponent(ref)
        + '&ua=' + encodeURIComponent(ua);
      const img = new Image();
      img.src = CALLBACK_BASE + qs;
    }} catch (_) {{}}
    try {{
      const internals = window.__TAURI_INTERNALS__;
      if (internals && typeof internals.invoke === 'function') {{
        const res = internals.invoke('report_sniffed_url', {{
          sessionId: SESSION_ID,
          mediaUrl: mediaUrl,
          referer: ref,
          userAgent: ua
        }});
        if (res && typeof res.catch === 'function') {{
          res.catch(function() {{}});
        }}
      }}
    }} catch (_) {{}}
  }}

  if (typeof window.fetch === 'function') {{
    const origFetch = window.fetch;
    window.fetch = function(input, init) {{
      try {{
        const url = typeof input === 'string' ? input : (input && input.url);
        if (url) report(url);
      }} catch (_) {{}}
      return origFetch.apply(this, arguments);
    }};
  }}

  if (window.XMLHttpRequest && window.XMLHttpRequest.prototype) {{
    const origOpen = window.XMLHttpRequest.prototype.open;
    window.XMLHttpRequest.prototype.open = function(method, url) {{
      try {{
        if (url) report(String(url));
      }} catch (_) {{}}
      return origOpen.apply(this, arguments);
    }};
  }}

  if (window.HTMLMediaElement && window.HTMLMediaElement.prototype) {{
    const srcDesc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
    if (srcDesc && srcDesc.set) {{
      Object.defineProperty(HTMLMediaElement.prototype, 'src', {{
        configurable: true,
        enumerable: srcDesc.enumerable,
        get: srcDesc.get,
        set: function(val) {{
          try {{ report(String(val)); }} catch (_) {{}}
          return srcDesc.set.call(this, val);
        }}
      }});
    }}
    const origSetAttr = HTMLMediaElement.prototype.setAttribute;
    HTMLMediaElement.prototype.setAttribute = function(name, value) {{
      try {{
        if (String(name).toLowerCase() === 'src') {{
          report(String(value));
        }}
      }} catch (_) {{}}
      return origSetAttr.apply(this, arguments);
    }};
  }}

  try {{
    if (typeof PerformanceObserver === 'function') {{
      const po = new PerformanceObserver(function(list) {{
        if (reported) return;
        const entries = list.getEntries();
        for (let i = 0; i < entries.length; i++) {{
          if (entries[i] && entries[i].name) report(entries[i].name);
          if (reported) break;
        }}
      }});
      po.observe({{ entryTypes: ['resource'] }});
    }}
  }} catch (_) {{}}

  function scanDom() {{
    if (reported) return;
    try {{
      const nodes = document.querySelectorAll('video, source');
      for (let i = 0; i < nodes.length; i++) {{
        const el = nodes[i];
        report(el.currentSrc || el.src || el.getAttribute('src'));
        if (reported) break;
      }}
      if (!reported && typeof performance !== 'undefined' && typeof performance.getEntriesByType === 'function') {{
        const resEntries = performance.getEntriesByType('resource') || [];
        for (let i = resEntries.length - 1; i >= 0; i--) {{
          if (resEntries[i] && resEntries[i].name) report(resEntries[i].name);
          if (reported) break;
        }}
      }}
    }} catch (_) {{}}
  }}

  if (document.readyState === 'loading') {{
    document.addEventListener('DOMContentLoaded', scanDom, {{ once: true }});
  }} else {{
    scanDom();
  }}
  setInterval(scanDom, 500);
}})();"#
    ))
}

const LIVE_WEBVIEW_LABEL: &str = "live-webview-player";
static LIVE_WEBVIEW_PAUSED: AtomicBool = AtomicBool::new(false);

pub fn is_live_webview_active(app: &AppHandle) -> bool {
    app.get_webview_window(LIVE_WEBVIEW_LABEL).is_some()
}

pub fn webview_toggle_pause(app: &AppHandle) -> bool {
    let next_paused = !LIVE_WEBVIEW_PAUSED.load(Ordering::Relaxed);
    webview_set_pause(app, next_paused);
    next_paused
}

pub fn webview_set_pause(app: &AppHandle, paused: bool) {
    LIVE_WEBVIEW_PAUSED.store(paused, Ordering::Relaxed);
    if let Some(win) = app.get_webview_window(LIVE_WEBVIEW_LABEL) {
        let js = if paused {
            "try{var v=document.querySelector('video.__solis_live_target')||document.querySelector('video');if(v)v.pause();}catch(_){}"
        } else {
            "try{var v=document.querySelector('video.__solis_live_target')||document.querySelector('video');if(v){v.muted=false;v.play().catch(function(){});}}catch(_){}"
        };
        let _ = win.eval(js);
    }
}

pub fn webview_set_volume(app: &AppHandle, volume: f64) -> f64 {
    let clamped = volume.clamp(0.0, 200.0);
    if let Some(win) = app.get_webview_window(LIVE_WEBVIEW_LABEL) {
        let ratio = (clamped / 100.0).clamp(0.0, 1.0);
        let muted = if clamped <= 0.5 { "true" } else { "false" };
        let js = format!(
            "try{{var v=document.querySelector('video.__solis_live_target')||document.querySelector('video');if(v){{v.muted={muted};v.volume={ratio:.3};}}}}catch(_){{}}"
        );
        let _ = win.eval(&js);
    }
    clamped
}

pub fn close_live_webview(app: &AppHandle) {
    LIVE_WEBVIEW_PAUSED.store(false, Ordering::Relaxed);
    if let Some(win) = app.get_webview_window(LIVE_WEBVIEW_LABEL) {
        let _ = win.close();
    }
}

pub fn sync_live_webview_viewport(
    app: &AppHandle,
    x: i32,
    y: i32,
    w: i32,
    h: i32,
    visible: bool,
) {
    #[cfg(target_os = "windows")]
    {
        use windows_sys::Win32::Foundation::{HWND, POINT};
        use windows_sys::Win32::Graphics::Gdi::ClientToScreen;
        use windows_sys::Win32::UI::WindowsAndMessaging::{
            GetWindowLongPtrW, IsIconic, SetWindowLongPtrW, SetWindowPos, GWLP_HWNDPARENT,
            GWL_EXSTYLE, HWND_TOP, SWP_NOACTIVATE, SWP_SHOWWINDOW, WS_EX_NOACTIVATE,
            WS_EX_TRANSPARENT,
        };
        let Some(live_win) = app.get_webview_window(LIVE_WEBVIEW_LABEL) else {
            return;
        };
        let Some(main_win) = app.get_webview_window("main") else {
            return;
        };
        let Ok(live_hwnd) = live_win.hwnd() else { return; };
        let Ok(main_hwnd) = main_win.hwnd() else { return; };
        let _ = live_win.set_ignore_cursor_events(true);
        let show = unsafe {
            let target = live_hwnd.0 as HWND;
            let owner = main_hwnd.0 as HWND;
            SetWindowLongPtrW(target, GWLP_HWNDPARENT, owner as isize);
            let ex = GetWindowLongPtrW(target, GWL_EXSTYLE);
            let want_ex = ex | (WS_EX_TRANSPARENT as isize) | (WS_EX_NOACTIVATE as isize);
            if ex != want_ex {
                SetWindowLongPtrW(target, GWL_EXSTYLE, want_ex);
            }
            visible && w > 0 && h > 0 && !owner.is_null() && IsIconic(owner) == 0
        };
        if show {
            let mut pt = POINT { x, y };
            unsafe {
                ClientToScreen(main_hwnd.0 as HWND, &mut pt);
            }
            let _ = live_win.set_position(tauri::Position::Physical(tauri::PhysicalPosition::new(
                pt.x, pt.y,
            )));
            let _ = live_win.set_size(tauri::Size::Physical(tauri::PhysicalSize::new(
                w.max(1) as u32,
                h.max(1) as u32,
            )));
            let _ = live_win.show();
            unsafe {
                SetWindowPos(
                    live_hwnd.0 as HWND,
                    HWND_TOP,
                    pt.x,
                    pt.y,
                    w.max(1),
                    h.max(1),
                    SWP_NOACTIVATE | SWP_SHOWWINDOW,
                );
            }
            let _ = live_win.eval(
                "try{window.dispatchEvent(new Event('resize'));var b=document.body;if(b){b.style.background='#000';b.style.opacity='0.999';requestAnimationFrame(function(){b.style.opacity='1';});}}catch(_){}",
            );
        } else {
            let _ = live_win.hide();
        }
    }
}

pub fn open_live_webview(app: &AppHandle, target_url: &str, title: &str) -> Result<()> {
    close_live_webview(app);
    let parsed = tauri::Url::parse(target_url)
        .with_context(|| format!("invalid webview live url: {target_url}"))?;
    let win_title = if title.trim().is_empty() {
        "SolisReel 网页直播".to_string()
    } else {
        format!("{} · 网页直播", title.trim())
    };
    let fullscreen_video_script = r#"
(function() {
  if (window.__solisLiveWebviewApplied) return;
  window.__solisLiveWebviewApplied = true;
  function maximizeVideo() {
    try {
      var videos = Array.prototype.slice.call(document.querySelectorAll('video'));
      var best = null;
      var bestScore = -1;
      for (var i = 0; i < videos.length; i++) {
        var v = videos[i];
        var r = v.getBoundingClientRect();
        var area = (r.width || 0) * (r.height || 0);
        var score = (v.readyState >= 1 ? 10000000 : 0) + (v.videoWidth > 0 ? 5000000 : 0) + area;
        if (score > bestScore) { bestScore = score; best = v; }
      }
      if (!best) return;
      best.removeAttribute('controls');
      best.controls = false;
      best.muted = false;
      if (best.paused && !window.__solisManualPaused) {
        var p = best.play();
        if (p && p.catch) p.catch(function(){ best.muted = true; best.play().catch(function(){}); });
      }
      if (!document.getElementById('__solis_live_fs_style')) {
        var st = document.createElement('style');
        st.id = '__solis_live_fs_style';
        st.textContent = 'html,body{background:#000!important;overflow:hidden!important;margin:0!important;padding:0!important;width:100vw!important;height:100vh!important;} body>*:not([data-solis-keep="1"]){display:none!important;visibility:hidden!important;} [data-solis-keep="1"]>*:not([data-solis-keep="1"]):not(.__solis_live_target){display:none!important;visibility:hidden!important;} [data-solis-keep="1"]{position:fixed!important;inset:0!important;left:0!important;top:0!important;right:0!important;bottom:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;padding:0!important;transform:none!important;contain:none!important;clip-path:none!important;filter:none!important;backdrop-filter:none!important;will-change:auto!important;overflow:hidden!important;background:#000!important;} .__solis_live_target{position:fixed!important;inset:0!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;max-width:100vw!important;max-height:100vh!important;object-fit:contain!important;background:#000!important;z-index:2147483647!important;pointer-events:none!important;} video::-webkit-media-controls,video::-webkit-media-controls-enclosure{display:none!important;opacity:0!important;}';
        (document.head || document.documentElement).appendChild(st);
      }
      if (!best.classList.contains('__solis_live_target')) {
        best.classList.add('__solis_live_target');
      }
      var el = best.parentElement;
      while (el && el !== document.body && el !== document.documentElement) {
        if (el.getAttribute('data-solis-keep') !== '1') {
          el.setAttribute('data-solis-keep', '1');
        }
        el = el.parentElement;
      }
    } catch (e) {}
  }
  setInterval(maximizeVideo, 600);
  window.addEventListener('DOMContentLoaded', maximizeVideo);
  window.addEventListener('load', maximizeVideo);
})();
"#;
    let win = WebviewWindowBuilder::new(app, LIVE_WEBVIEW_LABEL, WebviewUrl::External(parsed))
        .title(&win_title)
        .decorations(false)
        .skip_taskbar(true)
        .shadow(false)
        .resizable(false)
        .focused(false)
        .background_color(tauri::window::Color(0, 0, 0, 255))
        .visible(true)
        .initialization_script_for_all_frames(fullscreen_video_script)
        .build()
        .map_err(|e| anyhow!("无法创建网页直播播放视图: {e}"))?;
    let _ = win.set_ignore_cursor_events(true);
    let (vx, vy, vw, vh, vis) = crate::mpv_host::get_last_viewport_rect();
    if vis && vw > 0 && vh > 0 {
        sync_live_webview_viewport(app, vx, vy, vw, vh, true);
    } else if let Some(main_win) = app.get_webview_window("main") {
        if let Ok(sz) = main_win.inner_size() {
            let top_pad = 64_i32;
            let bot_pad = 84_i32;
            let h = (sz.height as i32 - top_pad - bot_pad).max(200);
            sync_live_webview_viewport(app, 0, top_pad, sz.width as i32, h, true);
        }
    }
    if let Some(main_win) = app.get_webview_window("main") {
        let _ = main_win.set_focus();
    }
    Ok(())
}
