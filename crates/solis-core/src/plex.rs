use crate::media_server::MediaServerConfig;
use crate::models::{
    Episode, HomeBundle, PlayRoute, ResolvedStream, SourceSite, VodCategory, VodDetail, VodItem,
};
use anyhow::{anyhow, Result};
use reqwest::Client;
use serde_json::Value;
use std::collections::HashMap;
use std::time::{Duration, Instant};

const PLEX_UA: &str = "SolisReel/1.0 (Plex)";

fn url_encode_component(input: &str) -> String {
    let mut out = String::with_capacity(input.len() * 2);
    for b in input.bytes() {
        let keep = b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~');
        if keep {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{:02X}", b));
        }
    }
    out
}

fn stable_plex_id(server_url: &str) -> String {
    let mut hash: u64 = 0xcbf29ce484222325;
    for b in format!("plex|{server_url}").bytes() {
        hash ^= b as u64;
        hash = hash.wrapping_mul(0x100000001b3);
    }
    format!("plex_{hash:016x}")
}

fn plex_thumb_url(cfg: &MediaServerConfig, path: &str) -> String {
    let p = path.trim();
    if p.is_empty() {
        return String::new();
    }
    if p.starts_with("http://") || p.starts_with("https://") {
        return p.to_string();
    }
    let sep = if p.contains('?') { '&' } else { '?' };
    let tok = cfg.token();
    if tok.is_empty() {
        format!("{}{}", cfg.server_url, p)
    } else {
        format!("{}{}{sep}X-Plex-Token={}", cfg.server_url, p, url_encode_component(tok))
    }
}

async fn plex_get_json(client: &Client, cfg: &MediaServerConfig, path_and_query: &str) -> Result<Value> {
    let sep = if path_and_query.contains('?') { '&' } else { '?' };
    let tok = cfg.token();
    let url = if tok.is_empty() {
        format!("{}{}", cfg.server_url, path_and_query)
    } else {
        format!("{}{}{sep}X-Plex-Token={}", cfg.server_url, path_and_query, url_encode_component(tok))
    };
    let mut req = client
        .get(&url)
        .header("Accept", "application/json")
        .header("User-Agent", PLEX_UA)
        .header("X-Plex-Product", "SolisReel")
        .header("X-Plex-Client-Identifier", &cfg.device_id)
        .timeout(Duration::from_secs(12));
    if !tok.is_empty() {
        req = req.header("X-Plex-Token", tok);
    }
    let resp = req.send().await.map_err(|e| anyhow!("请求 Plex 失败: {e}"))?;
    if !resp.status().is_success() {
        return Err(anyhow!("Plex 返回 HTTP {}", resp.status().as_u16()));
    }
    resp.json::<Value>().await.map_err(|e| anyhow!("解析 Plex JSON 失败: {e}"))
}

fn parse_plex_item(cfg: &MediaServerConfig, source: &SourceSite, item: &Value, latency_ms: u64) -> Option<VodItem> {
    let rating_key = item.get("ratingKey").and_then(|v| {
        v.as_str().map(String::from).or_else(|| v.as_i64().map(|n| n.to_string()))
    })?;
    let title = item.get("title").and_then(Value::as_str).unwrap_or("").trim();
    if title.is_empty() {
        return None;
    }
    let thumb = item
        .get("thumb")
        .and_then(Value::as_str)
        .or_else(|| item.get("parentThumb").and_then(Value::as_str))
        .unwrap_or("");
    let year = item
        .get("year")
        .and_then(|v| v.as_i64().map(|n| n.to_string()).or_else(|| v.as_str().map(String::from)))
        .unwrap_or_default();
    let kind = item.get("type").and_then(Value::as_str).unwrap_or("");
    let remarks = if let Some(r) = item.get("audienceRating").and_then(Value::as_f64) {
        format!("{r:.1}分")
    } else if let Some(cnt) = item.get("leafCount").and_then(Value::as_u64) {
        format!("共{cnt}集")
    } else if !year.is_empty() {
        year.clone()
    } else {
        kind.to_string()
    };
    Some(VodItem {
        vod_id: rating_key,
        vod_name: title.to_string(),
        vod_pic: plex_thumb_url(cfg, thumb),
        vod_remarks: remarks,
        type_name: item.get("librarySectionTitle").and_then(Value::as_str).unwrap_or(kind).to_string(),
        vod_year: year,
        vod_area: String::new(),
        source_id: source.id.clone(),
        source_name: source.name.clone(),
        action: String::new(),
        vod_tag: String::new(),
        latency_ms,
    })
}

pub async fn connect_and_build_source(
    client: &Client,
    name: Option<&str>,
    server_url: &str,
    api_key: Option<&str>,
) -> Result<SourceSite> {
    let clean_url = server_url.trim().trim_end_matches('/').to_string();
    let token = api_key.unwrap_or("").trim().to_string();
    if token.is_empty() {
        return Err(anyhow!("连接 Plex 需要填写 X-Plex-Token（在 API Key / Token 栏填写）"));
    }
    let cfg = MediaServerConfig {
        kind: "plex".to_string(),
        server_url: clean_url.clone(),
        username: String::new(),
        password: String::new(),
        api_key: token.clone(),
        access_token: token,
        user_id: String::new(),
        device_id: format!("solisreel-{}", uuid::Uuid::new_v4()),
    };
    let root = plex_get_json(client, &cfg, "/").await?;
    let friendly = root
        .get("MediaContainer")
        .and_then(|c| c.get("friendlyName"))
        .and_then(Value::as_str)
        .unwrap_or("Plex")
        .trim()
        .to_string();
    let display_name = name
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .unwrap_or_else(|| format!("Plex · {friendly}"));

    Ok(SourceSite {
        id: stable_plex_id(&clean_url),
        name: display_name,
        api: clean_url.clone(),
        enabled: true,
        avg_latency_ms: 80,
        failure_count: 0,
        last_ok_at: None,
        source_type: "plex".to_string(),
        ext: Some(serde_json::to_string(&cfg)?),
        jar_url: None,
        jar_md5: None,
        searchable: true,
        quick_search: true,
        base_url: Some(clean_url),
        group_name: Some("私有媒体库".to_string()),
    })
}

pub async fn fetch_home_bundle(client: &Client, source: &SourceSite) -> Result<HomeBundle> {
    let cfg = MediaServerConfig::from_source(source)?;
    let started = Instant::now();
    let sec_val = plex_get_json(client, &cfg, "/library/sections").await?;
    let mut classes = Vec::new();
    if let Some(dirs) = sec_val
        .get("MediaContainer")
        .and_then(|c| c.get("Directory"))
        .and_then(Value::as_array)
    {
        for d in dirs {
            let sec_type = d.get("type").and_then(Value::as_str).unwrap_or("");
            if !matches!(sec_type, "movie" | "show") {
                continue;
            }
            let key = d.get("key").and_then(Value::as_str).unwrap_or("").trim();
            let title = d.get("title").and_then(Value::as_str).unwrap_or("").trim();
            if !key.is_empty() && !title.is_empty() {
                classes.push(VodCategory {
                    type_id: key.to_string(),
                    type_name: title.to_string(),
                });
            }
        }
    }
    let recent_val = plex_get_json(client, &cfg, "/library/recentlyAdded?X-Plex-Container-Start=0&X-Plex-Container-Size=40")
        .await
        .unwrap_or(Value::Null);
    let latency_ms = started.elapsed().as_millis() as u64;
    let mut items = Vec::new();
    if let Some(meta) = recent_val
        .get("MediaContainer")
        .and_then(|c| c.get("Metadata"))
        .and_then(Value::as_array)
    {
        for m in meta {
            if let Some(it) = parse_plex_item(&cfg, source, m, latency_ms) {
                items.push(it);
            }
        }
    }
    Ok(HomeBundle {
        classes,
        items,
        filters: Value::Object(serde_json::Map::new()),
    })
}

pub async fn fetch_category(
    client: &Client,
    source: &SourceSite,
    type_id: &str,
    page: u32,
) -> Result<Vec<VodItem>> {
    let cfg = MediaServerConfig::from_source(source)?;
    let started = Instant::now();
    let start = page.saturating_sub(1) * 40;
    let path = format!(
        "/library/sections/{}/all?X-Plex-Container-Start={start}&X-Plex-Container-Size=40",
        url_encode_component(type_id)
    );
    let val = plex_get_json(client, &cfg, &path).await?;
    let latency_ms = started.elapsed().as_millis() as u64;
    let mut items = Vec::new();
    if let Some(meta) = val
        .get("MediaContainer")
        .and_then(|c| c.get("Metadata"))
        .and_then(Value::as_array)
    {
        for m in meta {
            if let Some(it) = parse_plex_item(&cfg, source, m, latency_ms) {
                items.push(it);
            }
        }
    }
    Ok(items)
}

fn extract_part_key(meta: &Value) -> Option<String> {
    meta.get("Media")
        .and_then(Value::as_array)
        .and_then(|arr| arr.first())
        .and_then(|m| m.get("Part"))
        .and_then(Value::as_array)
        .and_then(|parts| parts.first())
        .and_then(|p| p.get("key"))
        .and_then(Value::as_str)
        .map(String::from)
}

pub async fn fetch_detail(client: &Client, source: &SourceSite, vod_id: &str) -> Result<VodDetail> {
    let cfg = MediaServerConfig::from_source(source)?;
    let path = format!("/library/metadata/{}", url_encode_component(vod_id));
    let val = plex_get_json(client, &cfg, &path).await?;
    let meta = val
        .get("MediaContainer")
        .and_then(|c| c.get("Metadata"))
        .and_then(Value::as_array)
        .and_then(|arr| arr.first())
        .ok_or_else(|| anyhow!("未找到 Plex 条目: {vod_id}"))?;

    let title = meta.get("title").and_then(Value::as_str).unwrap_or("未命名").to_string();
    let thumb = meta.get("thumb").and_then(Value::as_str).unwrap_or("");
    let year = meta
        .get("year")
        .and_then(|v| v.as_i64().map(|n| n.to_string()).or_else(|| v.as_str().map(String::from)))
        .unwrap_or_default();
    let summary = meta.get("summary").and_then(Value::as_str).unwrap_or("").to_string();
    let kind = meta.get("type").and_then(Value::as_str).unwrap_or("movie");

    let actors = meta
        .get("Role")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|r| r.get("tag").and_then(Value::as_str))
                .take(8)
                .collect::<Vec<_>>()
                .join(" / ")
        })
        .unwrap_or_default();
    let directors = meta
        .get("Director")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|r| r.get("tag").and_then(Value::as_str))
                .take(4)
                .collect::<Vec<_>>()
                .join(" / ")
        })
        .unwrap_or_default();

    let mut episodes = Vec::new();
    if kind == "show" || kind == "season" {
        let leaves_path = format!("/library/metadata/{}/allLeaves", url_encode_component(vod_id));
        if let Ok(lv) = plex_get_json(client, &cfg, &leaves_path).await {
            if let Some(arr) = lv
                .get("MediaContainer")
                .and_then(|c| c.get("Metadata"))
                .and_then(Value::as_array)
            {
                for ep in arr {
                    if let Some(part_key) = extract_part_key(ep) {
                        let s_idx = ep.get("parentIndex").and_then(Value::as_u64).unwrap_or(1);
                        let e_idx = ep.get("index").and_then(Value::as_u64).unwrap_or(0);
                        let ep_title = ep.get("title").and_then(Value::as_str).unwrap_or("").trim();
                        let label = if e_idx > 0 && !ep_title.is_empty() {
                            format!("S{s_idx:02}E{e_idx:02} {ep_title}")
                        } else if e_idx > 0 {
                            format!("S{s_idx:02}E{e_idx:02}")
                        } else if !ep_title.is_empty() {
                            ep_title.to_string()
                        } else {
                            format!("第{}集", episodes.len() + 1)
                        };
                        episodes.push(Episode {
                            name: label,
                            url: format!("plex://{part_key}"),
                        });
                    }
                }
            }
        }
    } else if let Some(part_key) = extract_part_key(meta) {
        episodes.push(Episode {
            name: "原画直连".to_string(),
            url: format!("plex://{part_key}"),
        });
    }

    let routes = if episodes.is_empty() {
        Vec::new()
    } else {
        vec![PlayRoute {
            name: "Plex 原画直连".to_string(),
            episodes,
        }]
    };

    Ok(VodDetail {
        vod_id: vod_id.to_string(),
        vod_name: title,
        vod_pic: plex_thumb_url(&cfg, thumb),
        vod_remarks: year.clone(),
        vod_year: year,
        vod_area: String::new(),
        vod_actor: actors,
        vod_director: directors,
        vod_content: summary,
        source_id: source.id.clone(),
        source_name: source.name.clone(),
        routes,
        dialog: None,
        toast: None,
    })
}

pub async fn search_single(client: &Client, source: &SourceSite, keyword: &str) -> Result<Vec<VodItem>> {
    let cfg = MediaServerConfig::from_source(source)?;
    let started = Instant::now();
    let path = format!("/hubs/search?query={}&limit=25", url_encode_component(keyword.trim()));
    let val = plex_get_json(client, &cfg, &path).await?;
    let latency_ms = started.elapsed().as_millis() as u64;
    let mut items = Vec::new();
    if let Some(hubs) = val
        .get("MediaContainer")
        .and_then(|c| c.get("Hub"))
        .and_then(Value::as_array)
    {
        for hub in hubs {
            let hub_type = hub.get("type").and_then(Value::as_str).unwrap_or("");
            if !matches!(hub_type, "movie" | "show") {
                continue;
            }
            if let Some(meta) = hub.get("Metadata").and_then(Value::as_array) {
                for m in meta {
                    if let Some(it) = parse_plex_item(&cfg, source, m, latency_ms) {
                        items.push(it);
                    }
                }
            }
        }
    }
    Ok(items)
}

pub async fn resolve_play(source: &SourceSite, raw_url: &str) -> Result<ResolvedStream> {
    let cfg = MediaServerConfig::from_source(source)?;
    let part_key = raw_url.trim().strip_prefix("plex://").unwrap_or(raw_url.trim());
    let tok = cfg.token();
    let target_url = if part_key.starts_with("http://") || part_key.starts_with("https://") {
        part_key.to_string()
    } else {
        let sep = if part_key.contains('?') { '&' } else { '?' };
        if tok.is_empty() {
            format!("{}{}", cfg.server_url, part_key)
        } else {
            format!("{}{}{sep}X-Plex-Token={}", cfg.server_url, part_key, url_encode_component(tok))
        }
    };
    let mut headers = HashMap::new();
    headers.insert("User-Agent".to_string(), PLEX_UA.to_string());
    if !tok.is_empty() {
        headers.insert("X-Plex-Token".to_string(), tok.to_string());
    }
    Ok(ResolvedStream {
        url: target_url,
        headers,
    })
}
