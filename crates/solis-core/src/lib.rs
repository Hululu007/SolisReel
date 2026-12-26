pub mod cms;
pub mod models;
pub mod quark;
pub mod relay;
pub mod store;
pub mod spider;
pub mod logger;
pub mod media_extras;
pub mod media_server;
pub mod plex;
pub mod webdav_sync;

pub use models::*;
pub use relay::RelayServer;
pub use store::LocalStore;
pub use spider::{RuntimeComponentInfo, SpiderPlayResult, SpiderRuntimeManager};
pub use logger::AppLogBuffer;

use anyhow::Result;
use reqwest::Client;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

/// SolisReel 共享核心上下文（纯 Rust，不绑定桌面框架，便于未来编译为 Android JNI `.so`）
pub struct SolisCore {
    pub client: Client,
    pub store: Arc<LocalStore>,
    pub relay: Arc<RelayServer>,
    pub spider: Arc<SpiderRuntimeManager>,
    pub logs: Arc<AppLogBuffer>,
}

impl SolisCore {
    pub async fn init(store_path: impl AsRef<Path>) -> Result<Self> {
        let client = Client::builder()
            .tcp_nodelay(true)
            .pool_max_idle_per_host(16)
            .pool_idle_timeout(Duration::from_secs(90))
            .connect_timeout(Duration::from_secs(6))
            .build()?;
        let base_dir = store_path.as_ref().parent().filter(|p| !p.as_os_str().is_empty()).map(|p| p.to_path_buf()).unwrap_or_else(|| std::env::temp_dir().join("solis_reel"));
        let store = Arc::new(LocalStore::load_or_init(store_path).await?);
        let relay = Arc::new(RelayServer::start(client.clone()).await?);
        let spider = Arc::new(SpiderRuntimeManager::new(base_dir, client.clone()));
        let logs = Arc::new(AppLogBuffer::new());
        let settings = store.get_settings().await;
        let mut initial_cookies = settings.drive_cookies;
        if !settings.quark_cookie.trim().is_empty()
            && initial_cookies
                .get("quark")
                .map(|value| value.trim().is_empty())
                .unwrap_or(true)
        {
            initial_cookies.insert("quark".to_string(), settings.quark_cookie);
        }
        spider.set_drive_cookies(initial_cookies);
        logs.push("INFO", "core", "SolisCore initialized");
        Ok(Self {
            client,
            store,
            relay,
            spider,
            logs,
        })
    }
}
