use crate::models::{
    Episode, HomeBundle, PlayRoute, ResolvedStream, SourceSite, VodCategory, VodDetail, VodItem,
};
use anyhow::{anyhow, Result};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashMap;
use std::time::{Duration, Instant};

const MEDIA_SERVER_UA: &str = "SolisReel/1.0 (Emby-Jellyfin-WebDAV)";

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct MediaServerConfig {
    pub kind: String, // "emby" | "jellyfin" | "webdav"
    pub server_url: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub password: String,
    #[serde(default)]
    pub api_key: String,
    #[serde(default)]
    pub access_token: String,
    #[serde(default)]
    pub user_id: String,
    #[serde(default)]
    pub device_id: String,
}

impl MediaServerConfig {
    pub fn from_source(source: &SourceSite) -> Result<Self> {
        if let Some(ext) = source.ext.as_deref() {
            if let Ok(mut cfg) = serde_json::from_str::<MediaServerConfig>(ext) {
                if cfg.kind.trim().is_empty() {
                    cfg.kind = source.source_type.clone();
                }
                if cfg.server_url.trim().is_empty() {
                    cfg.server_url = source.api.clone();
                }
                cfg.server_url = cfg.server_url.trim().trim_end_matches('/').to_string();
                if cfg.device_id.trim().is_empty() {
                    cfg.device_id = format!("solisreel-{}", source.id);
                }
                return Ok(cfg);
            }
        }
        Ok(MediaServerConfig {
            kind: source.source_type.clone(),
            server_url: source.api.trim().trim_end_matches('/').to_string(),
            device_id: format!("solisreel-{}", source.id),
            ..Default::default()
        })
    }

    pub fn token(&self) -> &str {
        if !self.access_token.trim().is_empty() {
            self.access_token.trim()
        } else {
            self.api_key.trim()
        }
    }
}

fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(((input.len() + 2) / 3) * 4);
    let mut i = 0;
    while i < input.len() {
        let b0 = input[i];
        let b1 = if i + 1 < input.len() { input[i + 1] } else { 0 };
        let b2 = if i + 2 < input.len() { input[i + 2] } else { 0 };
        out.push(TABLE[(b0 >> 2) as usize] as char);
        out.push(TABLE[(((b0 & 0x03) << 4) | (b1 >> 4)) as usize] as char);
        if i + 1 < input.len() {
            out.push(TABLE[(((b1 & 0x0f) << 2) | (b2 >> 6)) as usize] as char);
        } else {
            out.push('=');
        }
        if i + 2 < input.len() {
            out.push(TABLE[(b2 & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
        i += 3;
    }
    out
}

fn basic_auth_header(username: &str, password: &str) -> Option<String> {
    if username.is_empty() && password.is_empty() {
        return None;
    }
    let raw = format!("{username}:{password}");
    Some(format!("Basic {}", base64_encode(raw.as_bytes())))
}

fn emby_auth_header(cfg: &MediaServerConfig) -> String {
    let dev_id = if cfg.device_id.trim().is_empty() {
        "solisreel-device"
    } else {
        cfg.device_id.trim()
    };
    let tok = cfg.token();
    if tok.is_empty() {
        format!(
            "MediaBrowser Client=\"SolisReel\", Device=\"SolisReel\", DeviceId=\"{dev_id}\", Version=\"1.0.0\""
        )
    } else {
        format!(
            "MediaBrowser Client=\"SolisReel\", Device=\"SolisReel\", DeviceId=\"{dev_id}\", Version=\"1.0.0\", Token=\"{tok}\""
        )
    }
}

fn url_encode_component(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for b in s.as_bytes() {
        let ch = *b as char;
        if ch.is_ascii_alphanumeric() || matches!(ch, '-' | '_' | '.' | '~') {
            out.push(ch);
        } else {
            out.push_str(&format!("%{:02X}", b));
        }
    }
    out
}

fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out: Vec<u8> = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(h1), Some(h2)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                out.push((h1 << 4) | h2);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn stable_server_id(kind: &str, seed: &str) -> String {
    let mut hash: u64 = 0xcbf29ce484222325;
    for b in seed.as_bytes() {
        hash ^= *b as u64;
        hash = hash.wrapping_mul(0x100000001b3);
    }
    format!("{kind}_{hash:016x}")
}

/// 连接并验证 Emby / Jellyfin / WebDAV 服务器，返回可直接写入 LocalStore 的 SourceSite
pub async fn connect_and_build_source(
    client: &Client,
    kind: &str,
    name: Option<&str>,
    server_url: &str,
    username: Option<&str>,
    password: Option<&str>,
    api_key: Option<&str>,
) -> Result<SourceSite> {
    let kind_norm = kind.trim().to_ascii_lowercase();
if kind_norm == "plex" {
    return crate::plex::connect_and_build_source(client, name, server_url, api_key).await;
}
    if !matches!(kind_norm.as_str(), "emby" | "jellyfin" | "webdav") {
        return Err(anyhow!("不支持的媒体库类型: {kind}（仅支持 emby / jellyfin / webdav）"));
    }
    let clean_url = server_url.trim().trim_end_matches('/').to_string();
    if !clean_url.starts_with("http://") && !clean_url.starts_with("https://") {
        return Err(anyhow!("服务器地址必须以 http:// 或 https:// 开头"));
    }
    let user_str = username.unwrap_or("").trim().to_string();
    let pass_str = password.unwrap_or("").to_string();
    let key_str = api_key.unwrap_or("").trim().to_string();

    let mut cfg = MediaServerConfig {
        kind: kind_norm.clone(),
        server_url: clean_url.clone(),
        username: user_str.clone(),
        password: pass_str.clone(),
        api_key: key_str.clone(),
        access_token: String::new(),
        user_id: String::new(),
        device_id: format!("solisreel-{}", uuid::Uuid::new_v4()),
    };

    let mut detected_server_name = String::new();

    if kind_norm == "emby" || kind_norm == "jellyfin" {
        if !key_str.is_empty() {
            // 使用 API Key 获取用户信息
            let users_url = format!("{clean_url}/Users?api_key={}", url_encode_component(&key_str));
            let resp = client
                .get(&users_url)
                .header("User-Agent", MEDIA_SERVER_UA)
                .header("X-Emby-Token", &key_str)
                .header("X-Emby-Authorization", emby_auth_header(&cfg))
                .timeout(Duration::from_secs(12))
                .send()
                .await
                .map_err(|e| anyhow!("连接服务器失败: {e}"))?;
            if !resp.status().is_success() {
                return Err(anyhow!("API Key 验证失败（HTTP {}）", resp.status().as_u16()));
            }
            let users_val: Value = resp.json().await.map_err(|e| anyhow!("解析用户列表失败: {e}"))?;
            let users = users_val.as_array().ok_or_else(|| anyhow!("服务器返回的用户列表格式异常"))?;
            let chosen = if !user_str.is_empty() {
                users
                    .iter()
                    .find(|u| u.get("Name").and_then(Value::as_str).map(|n| n.eq_ignore_ascii_case(&user_str)).unwrap_or(false))
                    .or_else(|| users.first())
            } else {
                users.first()
            };
            let uid = chosen
                .and_then(|u| u.get("Id"))
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            if uid.is_empty() {
                return Err(anyhow!("未在服务器上找到可用用户，请检查 API Key 权限"));
            }
            cfg.user_id = uid;
            cfg.access_token = key_str.clone();
        } else {
            if user_str.is_empty() {
                return Err(anyhow!("请填写用户名/密码，或直接提供 API Key"));
            }
            let auth_url = format!("{clean_url}/Users/AuthenticateByName");
            let body = serde_json::json!({
                "Username": user_str,
                "Pw": pass_str,
            });
            let resp = client
                .post(&auth_url)
                .header("User-Agent", MEDIA_SERVER_UA)
                .header("X-Emby-Authorization", emby_auth_header(&cfg))
                .header("Authorization", emby_auth_header(&cfg))
                .json(&body)
                .timeout(Duration::from_secs(12))
                .send()
                .await
                .map_err(|e| anyhow!("连接服务器失败: {e}"))?;
            if !resp.status().is_success() {
                return Err(anyhow!("账号或密码错误，登录失败（HTTP {}）", resp.status().as_u16()));
            }
            let val: Value = resp.json().await.map_err(|e| anyhow!("解析登录响应失败: {e}"))?;
            let token = val.get("AccessToken").and_then(Value::as_str).unwrap_or("").trim().to_string();
            let uid = val
                .get("User")
                .and_then(|u| u.get("Id"))
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            if token.is_empty() || uid.is_empty() {
                return Err(anyhow!("登录成功但未返回有效 AccessToken / UserId"));
            }
            cfg.access_token = token;
            cfg.user_id = uid;
        }
        // 尝试读取服务器名称
        let info_url = format!("{clean_url}/System/Info/Public");
        if let Ok(resp) = client
            .get(&info_url)
            .header("User-Agent", MEDIA_SERVER_UA)
            .timeout(Duration::from_secs(5))
            .send()
            .await
        {
            if let Ok(v) = resp.json::<Value>().await {
                if let Some(sn) = v.get("ServerName").and_then(Value::as_str) {
                    detected_server_name = sn.trim().to_string();
                }
            }
        }
    } else {
        // WebDAV PROPFIND Depth: 1 连通性验证
        let _ = webdav_propfind(client, &cfg, "").await?;
    }

    let fallback_host = url::Url::parse(&clean_url)
        .ok()
        .and_then(|u| u.host_str().map(str::to_string))
        .unwrap_or_else(|| kind_norm.clone());
    let prefix = match kind_norm.as_str() {
        "emby" => "Emby",
        "jellyfin" => "Jellyfin",
        _ => "WebDAV",
    };
    let final_name = name
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| {
            if !detected_server_name.is_empty() {
                format!("{prefix}·{detected_server_name}")
            } else {
                format!("{prefix}·{fallback_host}")
            }
        });

    let id = stable_server_id(&kind_norm, &format!("{clean_url}|{user_str}"));
    let ext_json = serde_json::to_string(&cfg)?;

    Ok(SourceSite {
        id,
        name: final_name,
        api: clean_url,
        enabled: true,
        avg_latency_ms: 200,
        failure_count: 0,
        last_ok_at: None,
        source_type: kind_norm,
        ext: Some(ext_json),
        jar_url: None,
        jar_md5: None,
        searchable: true,
        quick_search: true,
        base_url: None,
        group_name: Some("私人媒体库".to_string()),
    })
}

// ==================== Emby / Jellyfin 实现 ====================

fn emby_image_url(cfg: &MediaServerConfig, item_id: &str, tag: Option<&str>) -> String {
    let base = cfg.server_url.trim_end_matches('/');
    let tok = url_encode_component(cfg.token());
    if let Some(t) = tag.filter(|s| !s.is_empty()) {
        format!("{base}/Items/{item_id}/Images/Primary?maxHeight=600&quality=90&tag={t}&api_key={tok}")
    } else {
        format!("{base}/Items/{item_id}/Images/Primary?maxHeight=600&quality=90&api_key={tok}")
    }
}

fn emby_item_to_vod(item: &Value, cfg: &MediaServerConfig, source: &SourceSite, latency: u64) -> Option<VodItem> {
    let id = item.get("Id").and_then(Value::as_str)?.trim().to_string();
    let name = item.get("Name").and_then(Value::as_str).unwrap_or("").trim().to_string();
    if id.is_empty() || name.is_empty() {
        return None;
    }
    let item_type = item.get("Type").and_then(Value::as_str).unwrap_or("");
    let tag = item
        .get("ImageTags")
        .and_then(|t| t.get("Primary"))
        .and_then(Value::as_str);
    let pic = if tag.is_some() {
        emby_image_url(cfg, &id, tag)
    } else if let Some(series_id) = item.get("SeriesId").and_then(Value::as_str) {
        emby_image_url(cfg, series_id, None)
    } else {
        emby_image_url(cfg, &id, None)
    };
    let year = item
        .get("ProductionYear")
        .and_then(Value::as_i64)
        .map(|y| y.to_string())
        .unwrap_or_default();
    let rating = item
        .get("CommunityRating")
        .and_then(Value::as_f64)
        .map(|r| format!("{r:.1}分"))
        .unwrap_or_default();
    let type_label = match item_type {
        "Movie" => "电影",
        "Series" => "剧集",
        "Episode" => "单集",
        _ => "视频",
    };
    let remarks = if !rating.is_empty() {
        format!("{type_label} · {rating}")
    } else if !year.is_empty() {
        format!("{type_label} · {year}")
    } else {
        type_label.to_string()
    };

    Some(VodItem {
        vod_id: id,
        vod_name: name,
        vod_pic: pic,
        vod_remarks: remarks,
        type_name: type_label.to_string(),
        vod_year: year,
        vod_area: String::new(),
        source_id: source.id.clone(),
        source_name: source.name.clone(),
        action: String::new(),
        vod_tag: String::new(),
        latency_ms: latency,
    })
}

async fn emby_get_json(client: &Client, cfg: &MediaServerConfig, path_and_query: &str) -> Result<Value> {
    let base = cfg.server_url.trim_end_matches('/');
    let url = format!("{base}{path_and_query}");
    let resp = client
        .get(&url)
        .header("User-Agent", MEDIA_SERVER_UA)
        .header("X-Emby-Token", cfg.token())
        .header("X-Emby-Authorization", emby_auth_header(cfg))
        .header("Authorization", emby_auth_header(cfg))
        .timeout(Duration::from_secs(15))
        .send()
        .await?;
    if !resp.status().is_success() {
        return Err(anyhow!("媒体库请求失败（HTTP {}）", resp.status().as_u16()));
    }
    Ok(resp.json::<Value>().await?)
}

async fn emby_fetch_home(client: &Client, source: &SourceSite) -> Result<HomeBundle> {
    let cfg = MediaServerConfig::from_source(source)?;
    let start = Instant::now();
    let views_val = emby_get_json(client, &cfg, &format!("/Users/{}/Views", cfg.user_id)).await?;
    let mut classes: Vec<VodCategory> = Vec::new();
    if let Some(arr) = views_val.get("Items").and_then(Value::as_array) {
        for v in arr {
            let ctype = v.get("CollectionType").and_then(Value::as_str).unwrap_or("");
            if matches!(ctype, "music" | "books" | "photos" | "playlists" | "livetv") {
                continue;
            }
            let id = v.get("Id").and_then(Value::as_str).unwrap_or("").trim().to_string();
            let name = v.get("Name").and_then(Value::as_str).unwrap_or("").trim().to_string();
            if !id.is_empty() && !name.is_empty() {
                classes.push(VodCategory { type_id: id, type_name: name });
            }
        }
    }

    let latest_val = emby_get_json(
        client,
        &cfg,
        &format!(
            "/Users/{}/Items/Latest?Limit=30&IncludeItemTypes=Movie,Series,Video&Fields=Overview,ProductionYear,CommunityRating",
            cfg.user_id
        ),
    )
    .await
    .unwrap_or(Value::Array(Vec::new()));
    let latency = start.elapsed().as_millis() as u64;
    let mut items = Vec::new();
    if let Some(arr) = latest_val.as_array() {
        for item in arr {
            if let Some(vod) = emby_item_to_vod(item, &cfg, source, latency) {
                items.push(vod);
            }
        }
    }
    if items.is_empty() {
        if let Some(first_cat) = classes.first() {
            if let Ok(cat_items) = emby_fetch_category(client, source, &first_cat.type_id, 1).await {
                items = cat_items;
            }
        }
    }
    Ok(HomeBundle {
        classes,
        items,
        filters: Value::Null,
    })
}

async fn emby_fetch_category(
    client: &Client,
    source: &SourceSite,
    type_id: &str,
    page: u32,
) -> Result<Vec<VodItem>> {
    let cfg = MediaServerConfig::from_source(source)?;
    let start = Instant::now();
    let limit = 30u32;
    let start_index = page.saturating_sub(1) * limit;
    let path = format!(
        "/Users/{}/Items?ParentId={}&Recursive=true&IncludeItemTypes=Movie,Series,Video&SortBy=DateCreated,SortName&SortOrder=Descending&StartIndex={start_index}&Limit={limit}&Fields=Overview,ProductionYear,CommunityRating",
        cfg.user_id,
        url_encode_component(type_id)
    );
    let val = emby_get_json(client, &cfg, &path).await?;
    let latency = start.elapsed().as_millis() as u64;
    let mut items = Vec::new();
    if let Some(arr) = val.get("Items").and_then(Value::as_array) {
        for item in arr {
            if let Some(vod) = emby_item_to_vod(item, &cfg, source, latency) {
                items.push(vod);
            }
        }
    }
    Ok(items)
}

async fn emby_fetch_detail(client: &Client, source: &SourceSite, vod_id: &str) -> Result<VodDetail> {
    let cfg = MediaServerConfig::from_source(source)?;
    let item = emby_get_json(
        client,
        &cfg,
        &format!("/Users/{}/Items/{}", cfg.user_id, url_encode_component(vod_id)),
    )
    .await?;
    let name = item.get("Name").and_then(Value::as_str).unwrap_or(vod_id).to_string();
    let item_type = item.get("Type").and_then(Value::as_str).unwrap_or("");
    let tag = item.get("ImageTags").and_then(|t| t.get("Primary")).and_then(Value::as_str);
    let pic = emby_image_url(&cfg, vod_id, tag);
    let year = item.get("ProductionYear").and_then(Value::as_i64).map(|y| y.to_string()).unwrap_or_default();
    let overview = item.get("Overview").and_then(Value::as_str).unwrap_or("").to_string();
    let rating = item.get("CommunityRating").and_then(Value::as_f64).map(|r| format!("{r:.1}分")).unwrap_or_default();

    let mut actors = Vec::new();
    let mut directors = Vec::new();
    if let Some(people) = item.get("People").and_then(Value::as_array) {
        for p in people {
            let pname = p.get("Name").and_then(Value::as_str).unwrap_or("").trim();
            let ptype = p.get("Type").and_then(Value::as_str).unwrap_or("");
            if pname.is_empty() {
                continue;
            }
            if ptype == "Director" {
                directors.push(pname.to_string());
            } else if ptype == "Actor" && actors.len() < 8 {
                actors.push(pname.to_string());
            }
        }
    }

    let mut routes: Vec<PlayRoute> = Vec::new();
    if item_type == "Series" {
        let eps_val = emby_get_json(
            client,
            &cfg,
            &format!(
                "/Shows/{}/Episodes?UserId={}&Fields=MediaSources",
                url_encode_component(vod_id),
                cfg.user_id
            ),
        )
        .await?;
        let mut seasons: std::collections::BTreeMap<i64, Vec<Episode>> = std::collections::BTreeMap::new();
        if let Some(arr) = eps_val.get("Items").and_then(Value::as_array) {
            for ep in arr {
                let ep_id = ep.get("Id").and_then(Value::as_str).unwrap_or("").trim();
                if ep_id.is_empty() {
                    continue;
                }
                let s_num = ep.get("ParentIndexNumber").and_then(Value::as_i64).unwrap_or(1);
                let e_num = ep.get("IndexNumber").and_then(Value::as_i64).unwrap_or(0);
                let ep_name = ep.get("Name").and_then(Value::as_str).unwrap_or("").trim();
                let label = if e_num > 0 && !ep_name.is_empty() {
                    format!("第{e_num:02}集 {ep_name}")
                } else if e_num > 0 {
                    format!("第{e_num:02}集")
                } else if !ep_name.is_empty() {
                    ep_name.to_string()
                } else {
                    "播放".to_string()
                };
                let ms_id = ep
                    .get("MediaSources")
                    .and_then(Value::as_array)
                    .and_then(|a| a.first())
                    .and_then(|m| m.get("Id"))
                    .and_then(Value::as_str)
                    .unwrap_or("");
                let play_ref = if ms_id.is_empty() {
                    format!("emby_play://{ep_id}")
                } else {
                    format!("emby_play://{ep_id}|{ms_id}")
                };
                seasons.entry(s_num).or_default().push(Episode {
                    name: label,
                    url: play_ref,
                });
            }
        }
        for (s_num, eps) in seasons {
            let route_name = if s_num == 0 {
                "特别篇".to_string()
            } else {
                format!("第 {s_num} 季")
            };
            routes.push(PlayRoute {
                name: route_name,
                episodes: eps,
            });
        }
    } else {
        if let Some(ms_arr) = item.get("MediaSources").and_then(Value::as_array) {
            if !ms_arr.is_empty() {
                for (idx, ms) in ms_arr.iter().enumerate() {
                    let ms_id = ms.get("Id").and_then(Value::as_str).unwrap_or("");
                    let ms_name = ms.get("Name").and_then(Value::as_str).unwrap_or("").trim();
                    let route_label = if !ms_name.is_empty() && ms_arr.len() > 1 {
                        ms_name.to_string()
                    } else if ms_arr.len() > 1 {
                        format!("版本 {}", idx + 1)
                    } else {
                        "原画直连".to_string()
                    };
                    let play_ref = if ms_id.is_empty() {
                        format!("emby_play://{vod_id}")
                    } else {
                        format!("emby_play://{vod_id}|{ms_id}")
                    };
                    routes.push(PlayRoute {
                        name: route_label,
                        episodes: vec![Episode {
                            name: name.clone(),
                            url: play_ref,
                        }],
                    });
                }
            }
        }
        if routes.is_empty() {
            routes.push(PlayRoute {
                name: "原画直连".to_string(),
                episodes: vec![Episode {
                    name: name.clone(),
                    url: format!("emby_play://{vod_id}"),
                }],
            });
        }
    }

    Ok(VodDetail {
        vod_id: vod_id.to_string(),
        vod_name: name,
        vod_pic: pic,
        vod_remarks: rating,
        vod_year: year,
        vod_area: String::new(),
        vod_actor: actors.join(" / "),
        vod_director: directors.join(" / "),
        vod_content: overview,
        source_id: source.id.clone(),
        source_name: source.name.clone(),
        routes,
        dialog: None,
        toast: None,
    })
}

async fn emby_search(client: &Client, source: &SourceSite, keyword: &str) -> Result<Vec<VodItem>> {
    let cfg = MediaServerConfig::from_source(source)?;
    let start = Instant::now();
    let path = format!(
        "/Users/{}/Items?SearchTerm={}&Recursive=true&IncludeItemTypes=Movie,Series,Video&Limit=24&Fields=ProductionYear,CommunityRating",
        cfg.user_id,
        url_encode_component(keyword)
    );
    let val = emby_get_json(client, &cfg, &path).await?;
    let latency = start.elapsed().as_millis() as u64;
    let mut items = Vec::new();
    if let Some(arr) = val.get("Items").and_then(Value::as_array) {
        for item in arr {
            if let Some(vod) = emby_item_to_vod(item, &cfg, source, latency) {
                items.push(vod);
            }
        }
    }
    Ok(items)
}

async fn emby_resolve_play(source: &SourceSite, raw_url: &str) -> Result<ResolvedStream> {
    let cfg = MediaServerConfig::from_source(source)?;
    let rest = raw_url.strip_prefix("emby_play://").unwrap_or(raw_url);
    let mut parts = rest.splitn(2, '|');
    let item_id = parts.next().unwrap_or("").trim();
    let ms_id = parts.next().unwrap_or("").trim();
    if item_id.is_empty() {
        return Err(anyhow!("无效的 Emby 播放标识"));
    }
    let base = cfg.server_url.trim_end_matches('/');
    let tok = url_encode_component(cfg.token());
    let stream_url = if !ms_id.is_empty() {
        format!(
            "{base}/Videos/{item_id}/stream?static=true&MediaSourceId={}&api_key={tok}",
            url_encode_component(ms_id)
        )
    } else {
        format!("{base}/Videos/{item_id}/stream?static=true&api_key={tok}")
    };
    let mut headers = HashMap::new();
    headers.insert("User-Agent".to_string(), MEDIA_SERVER_UA.to_string());
    if !cfg.token().is_empty() {
        headers.insert("X-Emby-Token".to_string(), cfg.token().to_string());
    }
    Ok(ResolvedStream {
        url: stream_url,
        headers,
    })
}

// ==================== WebDAV (Alist / OpenList / NAS) 实现 ====================

#[derive(Debug, Clone)]
struct DavEntry {
    href: String,
    name: String,
    is_dir: bool,
    size_bytes: u64,
}

fn is_video_or_strm(name: &str) -> bool {
    let low = name.to_ascii_lowercase();
    matches!(
        low.rsplit('.').next().unwrap_or(""),
        "mp4" | "mkv" | "ts" | "m2ts" | "flv" | "mov" | "webm" | "avi" | "m4v" | "m3u8" | "wmv" | "rmvb" | "iso" | "strm"
    )
}

fn format_size(bytes: u64) -> String {
    if bytes == 0 {
        return String::new();
    }
    const GB: f64 = 1024.0 * 1024.0 * 1024.0;
    const MB: f64 = 1024.0 * 1024.0;
    if bytes as f64 >= GB {
        format!("{:.2} GB", bytes as f64 / GB)
    } else if bytes as f64 >= MB {
        format!("{:.1} MB", bytes as f64 / MB)
    } else {
        format!("{} KB", (bytes / 1024).max(1))
    }
}

fn extract_xml_tag_text(block: &str, local_tag: &str) -> Option<String> {
    let lower = block.to_ascii_lowercase();
    let needle = local_tag.to_ascii_lowercase();
    let mut pos = 0usize;
    while let Some(open_lt) = lower[pos..].find('<') {
        let start = pos + open_lt;
        let Some(open_gt_rel) = lower[start..].find('>') else { break };
        let open_gt = start + open_gt_rel;
        let tag_header = &lower[start + 1..open_gt];
        if !tag_header.starts_with('/') && !tag_header.starts_with('?') && !tag_header.starts_with('!') {
            let tag_name = tag_header.split_whitespace().next().unwrap_or("").trim_end_matches('/');
            let local = tag_name.rsplit(':').next().unwrap_or(tag_name);
            if local == needle {
                if tag_header.ends_with('/') {
                    return Some(String::new());
                }
                let content_start = open_gt + 1;
                // Find matching closing tag </...:local> or </local>
                let mut scan = content_start;
                while let Some(close_lt_rel) = lower[scan..].find("</") {
                    let close_lt = scan + close_lt_rel;
                    let Some(close_gt_rel) = lower[close_lt..].find('>') else { break };
                    let close_tag = lower[close_lt + 2..close_lt + close_gt_rel].trim();
                    let close_local = close_tag.rsplit(':').next().unwrap_or(close_tag);
                    if close_local == needle {
                        let raw = block[content_start..close_lt].trim();
                        let decoded = raw
                            .replace("&amp;", "&")
                            .replace("&lt;", "<")
                            .replace("&gt;", ">")
                            .replace("&quot;", "\"")
                            .replace("&apos;", "'");
                        return Some(decoded);
                    }
                    scan = close_lt + 2;
                }
            }
        }
        pos = open_gt + 1;
    }
    None
}

fn split_dav_responses(xml: &str) -> Vec<String> {
    let lower = xml.to_ascii_lowercase();
    let mut blocks = Vec::new();
    let mut pos = 0usize;
    while let Some(lt_rel) = lower[pos..].find('<') {
        let start = pos + lt_rel;
        let Some(gt_rel) = lower[start..].find('>') else { break };
        let header = &lower[start + 1..start + gt_rel];
        let tag_name = header.split_whitespace().next().unwrap_or("");
        let local = tag_name.rsplit(':').next().unwrap_or(tag_name);
        if !header.starts_with('/') && local == "response" {
            let mut scan = start + gt_rel + 1;
            let mut end_pos = None;
            while let Some(cl_rel) = lower[scan..].find("</") {
                let cl = scan + cl_rel;
                let Some(cgt_rel) = lower[cl..].find('>') else { break };
                let close_name = lower[cl + 2..cl + cgt_rel].trim();
                let close_local = close_name.rsplit(':').next().unwrap_or(close_name);
                if close_local == "response" {
                    end_pos = Some(cl + cgt_rel + 1);
                    break;
                }
                scan = cl + 2;
            }
            if let Some(ep) = end_pos {
                blocks.push(xml[start..ep].to_string());
                pos = ep;
                continue;
            }
        }
        pos = start + gt_rel + 1;
    }
    blocks
}

fn resolve_dav_target_url(base_url: &str, href_or_rel: &str) -> Result<String> {
    let trimmed = href_or_rel.trim();
    if trimmed.is_empty() {
        return Ok(format!("{}/", base_url.trim_end_matches('/')));
    }
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        return Ok(trimmed.to_string());
    }
    let parsed_base = url::Url::parse(&format!("{}/", base_url.trim_end_matches('/')))?;
    if trimmed.starts_with('/') {
        let origin = format!(
            "{}://{}{}",
            parsed_base.scheme(),
            parsed_base.host_str().unwrap_or(""),
            parsed_base.port().map(|p| format!(":{p}")).unwrap_or_default()
        );
        return Ok(format!("{origin}{trimmed}"));
    }
    Ok(parsed_base.join(trimmed)?.to_string())
}

async fn webdav_propfind(client: &Client, cfg: &MediaServerConfig, href_or_rel: &str) -> Result<Vec<DavEntry>> {
    let target_url = resolve_dav_target_url(&cfg.server_url, href_or_rel)?;
    let method = reqwest::Method::from_bytes(b"PROPFIND")?;
    let mut req = client
        .request(method, &target_url)
        .header("User-Agent", MEDIA_SERVER_UA)
        .header("Depth", "1")
        .header("Content-Type", "application/xml; charset=utf-8")
        .body(r#"<?xml version="1.0" encoding="utf-8"?><D:propfind xmlns:D="DAV:"><D:prop><D:displayname/><D:resourcetype/><D:getcontentlength/></D:prop></D:propfind>"#)
        .timeout(Duration::from_secs(15));
    if let Some(auth) = basic_auth_header(&cfg.username, &cfg.password) {
        req = req.header("Authorization", auth);
    }
    let resp = req.send().await.map_err(|e| anyhow!("连接 WebDAV 失败: {e}"))?;
    let status = resp.status();
    if !status.is_success() && status.as_u16() != 207 {
        return Err(anyhow!("WebDAV 访问失败（HTTP {}），请检查地址与账号密码", status.as_u16()));
    }
    let xml = resp.text().await?;
    let target_path = url::Url::parse(&target_url)
        .ok()
        .map(|u| percent_decode(u.path()).trim_end_matches('/').to_string())
        .unwrap_or_default();

    let mut out = Vec::new();
    for block in split_dav_responses(&xml) {
        let Some(href) = extract_xml_tag_text(&block, "href") else { continue };
        let decoded_href = percent_decode(&href);
        let entry_path = if decoded_href.starts_with("http://") || decoded_href.starts_with("https://") {
            url::Url::parse(&decoded_href)
                .ok()
                .map(|u| percent_decode(u.path()).trim_end_matches('/').to_string())
                .unwrap_or_default()
        } else {
            decoded_href.trim_end_matches('/').to_string()
        };
        if entry_path == target_path {
            continue; // skip self directory
        }
        let lower_block = block.to_ascii_lowercase();
        let is_dir = lower_block.contains("collection") || href.ends_with('/');
        let size_bytes = extract_xml_tag_text(&block, "getcontentlength")
            .and_then(|s| s.trim().parse::<u64>().ok())
            .unwrap_or(0);
        let fallback_name = entry_path.rsplit('/').next().unwrap_or("").trim().to_string();
        let display = extract_xml_tag_text(&block, "displayname")
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or(fallback_name);
        if display.is_empty() || display.starts_with('.') {
            continue;
        }
        out.push(DavEntry {
            href,
            name: display,
            is_dir,
            size_bytes,
        });
    }
    out.sort_by(|a, b| b.is_dir.cmp(&a.is_dir).then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase())));
    Ok(out)
}

fn dav_entry_to_vod(entry: &DavEntry, source: &SourceSite, latency: u64) -> Option<VodItem> {
    if !entry.is_dir && !is_video_or_strm(&entry.name) {
        return None;
    }
    let vod_id = if entry.is_dir {
        format!("dav_dir::{}", entry.href)
    } else {
        format!("dav_file::{}", entry.href)
    };
    let remarks = if entry.is_dir {
        "文件夹".to_string()
    } else {
        let sz = format_size(entry.size_bytes);
        if sz.is_empty() { "直链视频".to_string() } else { sz }
    };
    Some(VodItem {
        vod_id,
        vod_name: entry.name.clone(),
        vod_pic: String::new(),
        vod_remarks: remarks,
        type_name: if entry.is_dir { "目录".to_string() } else { "视频".to_string() },
        vod_year: String::new(),
        vod_area: String::new(),
        source_id: source.id.clone(),
        source_name: source.name.clone(),
        action: String::new(),
        vod_tag: String::new(),
        latency_ms: latency,
    })
}

async fn webdav_fetch_home(client: &Client, source: &SourceSite) -> Result<HomeBundle> {
    let cfg = MediaServerConfig::from_source(source)?;
    let start = Instant::now();
    let entries = webdav_propfind(client, &cfg, "").await?;
    let latency = start.elapsed().as_millis() as u64;
    let mut classes = Vec::new();
    let mut items = Vec::new();
    for e in &entries {
        if e.is_dir {
            classes.push(VodCategory {
                type_id: e.href.clone(),
                type_name: e.name.clone(),
            });
        }
        if let Some(v) = dav_entry_to_vod(e, source, latency) {
            items.push(v);
        }
    }
    Ok(HomeBundle {
        classes,
        items,
        filters: Value::Null,
    })
}

async fn webdav_fetch_category(client: &Client, source: &SourceSite, type_id: &str) -> Result<Vec<VodItem>> {
    let cfg = MediaServerConfig::from_source(source)?;
    let start = Instant::now();
    let entries = webdav_propfind(client, &cfg, type_id).await?;
    let latency = start.elapsed().as_millis() as u64;
    Ok(entries
        .iter()
        .filter_map(|e| dav_entry_to_vod(e, source, latency))
        .collect())
}

async fn webdav_fetch_detail(client: &Client, source: &SourceSite, vod_id: &str) -> Result<VodDetail> {
    let cfg = MediaServerConfig::from_source(source)?;
    if let Some(file_href) = vod_id.strip_prefix("dav_file::") {
        let title = percent_decode(file_href)
            .trim_end_matches('/')
            .rsplit('/')
            .next()
            .unwrap_or("WebDAV 视频")
            .to_string();
        return Ok(VodDetail {
            vod_id: vod_id.to_string(),
            vod_name: title.clone(),
            vod_pic: String::new(),
            vod_remarks: "WebDAV 原画直连".to_string(),
            vod_year: String::new(),
            vod_area: String::new(),
            vod_actor: String::new(),
            vod_director: String::new(),
            vod_content: format!("文件路径：{file_href}"),
            source_id: source.id.clone(),
            source_name: source.name.clone(),
            routes: vec![PlayRoute {
                name: "WebDAV 原画直连".to_string(),
                episodes: vec![Episode {
                    name: title,
                    url: format!("dav_play::{file_href}"),
                }],
            }],
            dialog: None,
            toast: None,
        });
    }

    let dir_href = vod_id.strip_prefix("dav_dir::").unwrap_or(vod_id);
    let dir_title = percent_decode(dir_href)
        .trim_end_matches('/')
        .rsplit('/')
        .next()
        .unwrap_or("WebDAV 目录")
        .to_string();
    let entries = webdav_propfind(client, &cfg, dir_href).await?;
    let mut routes: Vec<PlayRoute> = Vec::new();

    let direct_eps: Vec<Episode> = entries
        .iter()
        .filter(|e| !e.is_dir && is_video_or_strm(&e.name))
        .map(|e| Episode {
            name: e.name.clone(),
            url: format!("dav_play::{}", e.href),
        })
        .collect();
    if !direct_eps.is_empty() {
        routes.push(PlayRoute {
            name: "WebDAV 原画直连".to_string(),
            episodes: direct_eps,
        });
    }

    // 若文件夹下还有分季/子目录，自动展开一层作为独立线路
    for sub in entries.iter().filter(|e| e.is_dir).take(12) {
        if let Ok(sub_entries) = webdav_propfind(client, &cfg, &sub.href).await {
            let sub_eps: Vec<Episode> = sub_entries
                .iter()
                .filter(|e| !e.is_dir && is_video_or_strm(&e.name))
                .map(|e| Episode {
                    name: e.name.clone(),
                    url: format!("dav_play::{}", e.href),
                })
                .collect();
            if !sub_eps.is_empty() {
                routes.push(PlayRoute {
                    name: sub.name.clone(),
                    episodes: sub_eps,
                });
            }
        }
    }

    Ok(VodDetail {
        vod_id: vod_id.to_string(),
        vod_name: dir_title,
        vod_pic: String::new(),
        vod_remarks: format!("共 {} 组视频", routes.len()),
        vod_year: String::new(),
        vod_area: String::new(),
        vod_actor: String::new(),
        vod_director: String::new(),
        vod_content: format!("WebDAV 目录：{dir_href}"),
        source_id: source.id.clone(),
        source_name: source.name.clone(),
        routes,
        dialog: None,
        toast: None,
    })
}

async fn webdav_search(client: &Client, source: &SourceSite, keyword: &str) -> Result<Vec<VodItem>> {
    let cfg = MediaServerConfig::from_source(source)?;
    let kw_low = keyword.trim().to_ascii_lowercase();
    if kw_low.is_empty() {
        return Ok(Vec::new());
    }
    let start = Instant::now();
    let root_entries = webdav_propfind(client, &cfg, "").await?;
    let mut hits = Vec::new();
    let latency = start.elapsed().as_millis() as u64;
    for e in &root_entries {
        if e.name.to_ascii_lowercase().contains(&kw_low) {
            if let Some(v) = dav_entry_to_vod(e, source, latency) {
                hits.push(v);
            }
        }
    }
    for sub in root_entries.iter().filter(|e| e.is_dir).take(10) {
        if let Ok(sub_entries) = webdav_propfind(client, &cfg, &sub.href).await {
            let sub_lat = start.elapsed().as_millis() as u64;
            for e in &sub_entries {
                if e.name.to_ascii_lowercase().contains(&kw_low) {
                    if let Some(v) = dav_entry_to_vod(e, source, sub_lat) {
                        hits.push(v);
                    }
                }
            }
        }
    }
    Ok(hits)
}

async fn webdav_resolve_play(client: &Client, source: &SourceSite, raw_url: &str) -> Result<ResolvedStream> {
    let cfg = MediaServerConfig::from_source(source)?;
    let href = raw_url.strip_prefix("dav_play://").unwrap_or(raw_url);
    let target_url = resolve_dav_target_url(&cfg.server_url, href)?;
    let mut headers = HashMap::new();
    headers.insert("User-Agent".to_string(), MEDIA_SERVER_UA.to_string());
    if let Some(auth) = basic_auth_header(&cfg.username, &cfg.password) {
        headers.insert("Authorization".to_string(), auth);
    }

    // 若为 .strm 文件，自动读取内部真实直链地址
    if target_url.split('?').next().unwrap_or("").to_ascii_lowercase().ends_with(".strm") {
        let mut req = client
            .get(&target_url)
            .header("User-Agent", MEDIA_SERVER_UA)
            .timeout(Duration::from_secs(10));
        if let Some(auth) = headers.get("Authorization") {
            req = req.header("Authorization", auth);
        }
        let resp = req.send().await?;
        let text = resp.text().await?;
        if let Some(first_url) = text
            .lines()
            .map(str::trim)
            .find(|l| l.starts_with("http://") || l.starts_with("https://"))
        {
            return Ok(ResolvedStream {
                url: first_url.to_string(),
                headers: HashMap::new(),
            });
        }
    }

    Ok(ResolvedStream {
        url: target_url,
        headers,
    })
}

// ==================== 统一对外入口 ====================

pub async fn fetch_home_bundle(client: &Client, source: &SourceSite) -> Result<HomeBundle> {
    match source.source_type.as_str() {
        "emby" | "jellyfin" => emby_fetch_home(client, source).await,
        "webdav" => webdav_fetch_home(client, source).await,
"plex" => crate::plex::fetch_home_bundle(client, source).await,
        other => Err(anyhow!("未知媒体库类型: {other}")),
    }
}

pub async fn fetch_category(
    client: &Client,
    source: &SourceSite,
    type_id: &str,
    page: u32,
) -> Result<Vec<VodItem>> {
    match source.source_type.as_str() {
        "emby" | "jellyfin" => emby_fetch_category(client, source, type_id, page).await,
        "webdav" => webdav_fetch_category(client, source, type_id).await,
"plex" => crate::plex::fetch_category(client, source, type_id, page).await,
        other => Err(anyhow!("未知媒体库类型: {other}")),
    }
}

pub async fn fetch_detail(client: &Client, source: &SourceSite, vod_id: &str) -> Result<VodDetail> {
    match source.source_type.as_str() {
        "emby" | "jellyfin" => emby_fetch_detail(client, source, vod_id).await,
        "webdav" => webdav_fetch_detail(client, source, vod_id).await,
"plex" => crate::plex::fetch_detail(client, source, vod_id).await,
        other => Err(anyhow!("未知媒体库类型: {other}")),
    }
}

pub async fn search_single(client: &Client, source: &SourceSite, keyword: &str) -> Result<Vec<VodItem>> {
    match source.source_type.as_str() {
        "emby" | "jellyfin" => emby_search(client, source, keyword).await,
        "webdav" => webdav_search(client, source, keyword).await,
        "plex" => crate::plex::search_single(client, source, keyword).await,
        other => Err(anyhow!("未知媒体库类型: {other}")),
    }
}

pub async fn resolve_play(client: &Client, source: &SourceSite, raw_url: &str) -> Result<ResolvedStream> {
    match source.source_type.as_str() {
        "emby" | "jellyfin" => emby_resolve_play(source, raw_url).await,
        "webdav" => webdav_resolve_play(client, source, raw_url).await,
        "plex" => crate::plex::resolve_play(client, source, raw_url).await,
        other => Err(anyhow!("未知媒体库类型: {other}")),
    }
}
