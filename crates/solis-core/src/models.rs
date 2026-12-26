use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// 影视订阅源站点（标准 MacCMS v10 / TVBox JSON 源）
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SourceSite {
    pub id: String,
    pub name: String,
    pub api: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default = "default_latency")]
    pub avg_latency_ms: u64,
    #[serde(default)]
    pub failure_count: u32,
    #[serde(default)]
    pub last_ok_at: Option<i64>,
    #[serde(default = "default_source_type")]
    pub source_type: String,
    #[serde(default)]
    pub ext: Option<String>,
    /// 站点专属或继承自顶层 `spider` 字段的 JAR URL（已剥离 `;md5;` 后缀）
    #[serde(default)]
    pub jar_url: Option<String>,
    /// 对应 JAR 的 MD5 校验值（用于本地缓存键与完整性校验）
    #[serde(default)]
    pub jar_md5: Option<String>,
    /// 是否允许搜索（默认 true，对应 TVBox `searchable: 0/1`）
    #[serde(default = "default_true")]
    pub searchable: bool,
    /// 是否允许快速搜索（对应 TVBox `quickSearch: 0/1`）
    #[serde(default = "default_true")]
    pub quick_search: bool,
    /// 所属订阅配置基地址（用于解析相对路径 `./jar/...`、`./js/...`、`./py/...`）
    #[serde(default)]
    pub base_url: Option<String>,
    #[serde(default)]
    pub group_name: Option<String>,
}

impl SourceSite {
    pub fn is_spider(&self) -> bool {
        self.source_type.starts_with("spider_")
    }

    pub fn is_media_server(&self) -> bool {
        matches!(
            self.source_type.as_str(),
            "emby" | "jellyfin" | "webdav" | "plex"
        )
    }

    pub fn is_direct_http(&self) -> bool {
        matches!(
            self.source_type.as_str(),
            "maccms_v10" | "maccms_xml" | "tvbox_t4" | "emby" | "jellyfin" | "webdav" | "plex"
        )
    }
}

fn default_true() -> bool {
    true
}

fn default_latency() -> u64 {
    800
}

fn default_source_type() -> String {
    "maccms_v10".to_string()
}

/// 列表/搜索卡片影视条目
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VodItem {
    pub vod_id: String,
    pub vod_name: String,
    #[serde(default)]
    pub vod_pic: String,
    #[serde(default)]
    pub vod_remarks: String,
    #[serde(default)]
    pub type_name: String,
    #[serde(default)]
    pub vod_year: String,
    #[serde(default)]
    pub vod_area: String,
    pub source_id: String,
    pub source_name: String,
    #[serde(default)]
    pub action: String,
    #[serde(default)]
    pub vod_tag: String,
    #[serde(default)]
    pub latency_ms: u64,
}

/// 站点分类标签
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct VodCategory {
    pub type_id: String,
    pub type_name: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct HomeBundle {
    #[serde(default)]
    pub classes: Vec<VodCategory>,
    #[serde(default)]
    pub items: Vec<VodItem>,
    #[serde(default)]
    pub filters: serde_json::Value,
}

/// 首页片单聚合返回（包含分类列表、动态筛选条件与影片列表）
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct HomeFeed {
    #[serde(default)]
    pub classes: Vec<VodCategory>,
    #[serde(default)]
    pub list: Vec<VodItem>,
    #[serde(default)]
    pub filters: serde_json::Value,
}

/// 单个播放集数
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct Episode {
    pub name: String,
    pub url: String,
}

/// 播放线路（对应 vod_play_from 拆分后的某一路）
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PlayRoute {
    pub name: String,
    pub episodes: Vec<Episode>,
}

/// 影视详情
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VodDetail {
    pub vod_id: String,
    pub vod_name: String,
    #[serde(default)]
    pub vod_pic: String,
    #[serde(default)]
    pub vod_remarks: String,
    #[serde(default)]
    pub vod_year: String,
    #[serde(default)]
    pub vod_area: String,
    #[serde(default)]
    pub vod_actor: String,
    #[serde(default)]
    pub vod_director: String,
    #[serde(default)]
    pub vod_content: String,
    pub source_id: String,
    pub source_name: String,
    pub routes: Vec<PlayRoute>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub dialog: Option<serde_json::Value>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub toast: Option<String>,
}

/// 观看历史记录（支持片头片尾跳过记忆、夸克直链/剧集续播）
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HistoryRecord {
    pub key: String,
    pub vod_id: String,
    pub source_id: String,
    pub source_name: String,
    pub vod_name: String,
    #[serde(default)]
    pub vod_pic: String,
    #[serde(default)]
    pub route_name: String,
    #[serde(default)]
    pub episode_index: usize,
    #[serde(default)]
    pub episode_name: String,
    #[serde(default)]
    pub play_url: String,
    #[serde(default)]
    pub position_secs: f64,
    #[serde(default)]
    pub duration_secs: f64,
    #[serde(default)]
    pub skip_intro_secs: f64,
    #[serde(default)]
    pub skip_outro_secs: f64,
    pub updated_at: i64,
    #[serde(default)]
    pub is_quark: bool,
    #[serde(default)]
    pub quark_fid: Option<String>,
    #[serde(default)]
    pub custom_headers: HashMap<String, String>,
}

/// 收藏记录
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FavoriteRecord {
    pub key: String,
    pub vod_id: String,
    pub source_id: String,
    pub source_name: String,
    pub vod_name: String,
    #[serde(default)]
    pub vod_pic: String,
    #[serde(default)]
    pub vod_remarks: String,
    pub added_at: i64,
}

/// 应用全局设置
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct AppSettings {
    /// "dark" (OLED 真黑) 或 "light" (极简浅色)
    pub theme: String,
    /// "auto-copy" | "auto-safe" | "d3d11va" | "no"
    pub hwdec: String,
    /// 是否开启 240Hz OLED 运动平滑插值 (video-sync=display-resample + interpolation=yes + tscale=oversample)
    pub interpolation_240hz: bool,
    /// 默认音量 0.0 - 200.0
    pub default_volume: f64,
    /// 默认倍速 0.25 - 4.0
    pub default_speed: f64,
    /// mpv demuxer 最大内存缓存 (MiB)
    pub cache_max_mb: u32,
    /// mpv 预读缓冲秒数
    pub readahead_secs: u32,
    /// 全局默认片头跳过秒数
    pub skip_intro_secs: f64,
    /// 全局默认片尾跳过秒数（倒数多少秒触发连播）
    pub skip_outro_secs: f64,
    /// 是否自动连播下一集
    pub auto_next: bool,
    /// "embedded" (主窗口原生子窗口嵌入) | "standalone" (独立原生窗口兜底)
    pub player_window_mode: String,
    /// 单源搜索超时（秒）
    pub search_timeout_secs: u64,
    /// 夸克网盘 Cookie
    pub quark_cookie: String,
    /// 多网盘 Cookie 映射（"quark" | "uc" | "baidu" | "pan115" | "aliyun"）
    #[serde(default)]
    pub drive_cookies: HashMap<String, String>,
    pub render_mode: String,
    pub ui_style: String,
    pub font_scale: u32,
    pub text_color_preset: String,
    pub show_home_search: bool,
    pub poster_columns: u32,
    pub poster_size: String,
    pub poster_style: String,
    pub pagination_mode: String,
    pub auto_resume: bool,
    pub player_buttons: HashMap<String, bool>,
    /// 启动一次后记住自启的蜘蛛运行组件列表（"jvm" | "js" | "python"）
    #[serde(default)]
    pub auto_start_runtimes: Vec<String>,
    /// 默认画面比例模式（"auto" | "fill" | "stretch" | "16:9" | "4:3" | "2.35:1"）
    #[serde(default = "default_aspect_mode_val")]
    pub default_aspect_mode: String,
    /// 自定义外部播放器路径（如 PotPlayerMini64.exe / mpv.exe / vlc.exe）
    #[serde(default)]
    pub external_player_path: String,
    /// 播放视频时阻止系统息屏/休眠
    #[serde(default = "default_true_val")]
    pub prevent_sleep: bool,
    /// 内容过滤屏蔽关键词（逗号或换行分隔，匹配片名/备注）
    #[serde(default)]
    pub blocked_keywords: String,
    /// 自定义直播全局默认 User-Agent（频道未指定 UA 时生效）
    #[serde(default)]
    pub live_user_agent: String,
    /// 是否启用老板键（Alt+Q 一键暂停并最小化窗口）
    #[serde(default = "default_true_val")]
    pub boss_key_enabled: bool,
#[serde(default)]
pub audio_passthrough: bool,
#[serde(default = "default_shader_preset_val")]
pub shader_preset: String,
#[serde(default)]
pub webdav_sync_url: String,
#[serde(default)]
pub webdav_sync_user: String,
#[serde(default)]
pub webdav_sync_pass: String,
#[serde(default = "default_webdav_sync_path_val")]
pub webdav_sync_path: String,
}

fn default_aspect_mode_val() -> String {
    "auto".to_string()
}

fn default_true_val() -> bool {
    true
}

fn default_shader_preset_val() -> String {
    "off".to_string()
}

fn default_webdav_sync_path_val() -> String {
    "/SolisReel/backup.json".to_string()
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            theme: "dark".to_string(),
            hwdec: "auto-copy".to_string(),
            interpolation_240hz: true,
            default_volume: 100.0,
            default_speed: 1.0,
            cache_max_mb: 256,
            readahead_secs: 60,
            skip_intro_secs: 0.0,
            skip_outro_secs: 0.0,
            auto_next: true,
            player_window_mode: "embedded".to_string(),
            search_timeout_secs: 6,
            quark_cookie: String::new(),
            drive_cookies: HashMap::new(),
            render_mode: "adaptive".to_string(),
            ui_style: "glass".to_string(),
            font_scale: 100,
            text_color_preset: "auto".to_string(),
            show_home_search: true,
            poster_columns: 6,
            poster_size: "standard".to_string(),
            poster_style: "rounded".to_string(),
            pagination_mode: "buttons".to_string(),
            auto_resume: true,
            player_buttons: HashMap::new(),
            auto_start_runtimes: Vec::new(),
            default_aspect_mode: "auto".to_string(),
            external_player_path: String::new(),
            prevent_sleep: true,
            blocked_keywords: String::new(),
            live_user_agent: String::new(),
            boss_key_enabled: true,
audio_passthrough: false,
shader_preset: "off".to_string(),
webdav_sync_url: String::new(),
webdav_sync_user: String::new(),
webdav_sync_pass: String::new(),
webdav_sync_path: "/SolisReel/backup.json".to_string(),
        }
    }
}

/// 音轨/字幕轨信息
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MediaTrack {
    pub id: i64,
    pub track_type: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub lang: String,
    #[serde(default)]
    pub codec: String,
    #[serde(default)]
    pub selected: bool,
}

/// 实时播放器遥测数据（合并 libmpv 与 Axum Relay 状态）
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct PlayerTelemetry {
    pub playing: bool,
    pub paused: bool,
    pub eof: bool,
    pub time_pos: f64,
    pub duration: f64,
    pub video_width: i64,
    pub video_height: i64,
    pub video_codec: String,
    #[serde(default)]
    pub audio_codec: String,
    #[serde(default)]
    pub audio_sample_rate: i64,
    #[serde(default)]
    pub audio_bitrate: i64,
    #[serde(default)]
    pub audio_format: String,
    pub estimated_vf_fps: f64,
    pub demuxer_cache_duration: f64,
    pub volume: f64,
    pub speed: f64,
    pub interpolation_240hz: bool,
    pub hwdec: String,
    pub speed_mbps: f64,
    pub prefetch_hits: u64,
    pub relay_active: bool,
    pub audio_tracks: Vec<MediaTrack>,
    pub subtitle_tracks: Vec<MediaTrack>,
    pub current_aid: Option<i64>,
    pub current_sid: Option<i64>,
}

/// 并发搜索单个源的健康状态
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SourceHealth {
    pub source_id: String,
    pub source_name: String,
    pub ok: bool,
    pub latency_ms: u64,
    pub count: usize,
    #[serde(default)]
    pub error: Option<String>,
}

/// 并发搜索返回结果
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SearchResponse {
    pub items: Vec<VodItem>,
    pub sources: Vec<SourceHealth>,
}

/// 夸克网盘文件/目录项
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QuarkFileItem {
    pub fid: String,
    pub file_name: String,
    pub pdir_fid: String,
    pub size: u64,
    pub is_dir: bool,
    pub is_video: bool,
    pub updated_at: i64,
    #[serde(default)]
    pub format_type: String,
}

/// 夸克网盘目录浏览响应
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QuarkDirResponse {
    pub pdir_fid: String,
    pub items: Vec<QuarkFileItem>,
    pub total: usize,
}

/// 夸克网盘免转存直链与播放请求头
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QuarkDirectLink {
    pub fid: String,
    pub file_name: String,
    pub url: String,
    pub size: u64,
    pub headers: HashMap<String, String>,
}

/// 夸克账户信息
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QuarkAccountInfo {
    pub logged_in: bool,
    pub nickname: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub message: String,
}

/// IPTV 直播源配置
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LiveSource {
    pub id: String,
    pub name: String,
    pub url: String,
    #[serde(default)]
    pub ua: Option<String>,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

/// IPTV 直播频道条目
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LiveChannel {
    pub name: String,
    #[serde(default)]
    pub group: String,
    pub url: String,
    #[serde(default)]
    pub logo: String,
    #[serde(default)]
    pub ua: Option<String>,
}

/// 官采/第三方解析接口
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ParseEndpoint {
    pub name: String,
    pub url: String,
    #[serde(default)]
    pub parse_type: i64,
}

/// 订阅导入统计摘要
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ImportSummary {
    pub sources_added: usize,
    pub lives_added: usize,
    pub parses_added: usize,
    pub skipped_android_dex: usize,
    #[serde(default)]
    pub spider_jar_count: usize,
    #[serde(default)]
    pub spider_js_count: usize,
    #[serde(default)]
    pub spider_py_count: usize,
    pub sources: Vec<SourceSite>,
    pub lives: Vec<LiveSource>,
    pub message: String,
}

/// 解析后的直链与附加请求头
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ResolvedStream {
    pub url: String,
    #[serde(default)]
    pub headers: HashMap<String, String>,
}
