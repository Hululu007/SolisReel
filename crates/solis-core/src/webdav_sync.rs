use anyhow::{anyhow, Result};
use reqwest::{Client, Method};
use std::time::Duration;

const SYNC_UA: &str = "SolisReel/1.0 (WebDAV-Sync)";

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

fn basic_auth(username: &str, password: &str) -> Option<String> {
    if username.trim().is_empty() && password.is_empty() {
        return None;
    }
    Some(format!(
        "Basic {}",
        base64_encode(format!("{}:{password}", username.trim()).as_bytes())
    ))
}

fn normalize_remote_path(remote_path: &str) -> String {
    let trimmed = remote_path.trim();
    if trimmed.is_empty() {
        return "/SolisReel/backup.json".to_string();
    }
    if trimmed.starts_with('/') {
        trimmed.to_string()
    } else {
        format!("/{trimmed}")
    }
}

fn join_webdav_url(base_url: &str, remote_path: &str) -> Result<String> {
    let base = base_url.trim().trim_end_matches('/');
    if !base.starts_with("http://") && !base.starts_with("https://") {
        return Err(anyhow!("WebDAV 地址必须以 http 或 https 开头"));
    }
    let path = normalize_remote_path(remote_path);
    Ok(format!("{base}{path}"))
}

pub async fn push_backup(
    client: &Client,
    base_url: &str,
    username: &str,
    password: &str,
    remote_path: &str,
    payload_json: &str,
) -> Result<String> {
    let target_url = join_webdav_url(base_url, remote_path)?;
    let base = base_url.trim().trim_end_matches('/');
    let norm_path = normalize_remote_path(remote_path);
    let auth = basic_auth(username, password);

    let segments: Vec<&str> = norm_path.trim_start_matches('/').split('/').collect();
    if segments.len() > 1 {
        let mut accum = String::new();
        for seg in &segments[..segments.len() - 1] {
            if seg.is_empty() {
                continue;
            }
            accum.push('/');
            accum.push_str(seg);
            let dir_url = format!("{base}{accum}/");
            if let Ok(mkcol) = Method::from_bytes(b"MKCOL") {
                let mut req = client
                    .request(mkcol, &dir_url)
                    .header("User-Agent", SYNC_UA)
                    .timeout(Duration::from_secs(10));
                if let Some(ref a) = auth {
                    req = req.header("Authorization", a);
                }
                let _ = req.send().await;
            }
        }
    }

    let mut req = client
        .put(&target_url)
        .header("User-Agent", SYNC_UA)
        .header("Content-Type", "application/json; charset=utf-8")
        .timeout(Duration::from_secs(20))
        .body(payload_json.to_string());
    if let Some(ref a) = auth {
        req = req.header("Authorization", a);
    }
    let resp = req.send().await.map_err(|e| anyhow!("WebDAV 上传失败: {e}"))?;
    let status = resp.status();
    if !status.is_success() {
        return Err(anyhow!("WebDAV 上传失败（HTTP {}），请检查地址、路径与账号密码", status.as_u16()));
    }
    let kb = (payload_json.len() as f64) / 1024.0;
    Ok(format!("已推送云端备份至 {norm_path}（{kb:.1} KB）"))
}

pub async fn pull_backup(
    client: &Client,
    base_url: &str,
    username: &str,
    password: &str,
    remote_path: &str,
) -> Result<String> {
    let target_url = join_webdav_url(base_url, remote_path)?;
    let auth = basic_auth(username, password);
    let mut req = client
        .get(&target_url)
        .header("User-Agent", SYNC_UA)
        .timeout(Duration::from_secs(20));
    if let Some(ref a) = auth {
        req = req.header("Authorization", a);
    }
    let resp = req.send().await.map_err(|e| anyhow!("WebDAV 拉取失败: {e}"))?;
    let status = resp.status();
    if status.as_u16() == 404 {
        return Err(anyhow!("云端尚未找到备份文件，请先在一台设备上点击「推送到云端」"));
    }
    if !status.is_success() {
        return Err(anyhow!("WebDAV 拉取失败（HTTP {}），请检查地址与账号密码", status.as_u16()));
    }
    let text = resp.text().await.map_err(|e| anyhow!("读取云端备份内容失败: {e}"))?;
    if text.trim().is_empty() {
        return Err(anyhow!("云端备份文件为空"));
    }
    Ok(text)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_normalize_remote_path() {
        assert_eq!(normalize_remote_path("SolisReel/backup.json"), "/SolisReel/backup.json");
        assert_eq!(normalize_remote_path(""), "/SolisReel/backup.json");
    }
}
