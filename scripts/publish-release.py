#!/usr/bin/env python3
"""
通用 GitHub Release 发布 / 上传 APK 脚本（仅依赖 Python 标准库）。

令牌来源优先级：
  1. 环境变量 GH_TOKEN 或 GITHUB_TOKEN
  2. 本机 Git Credential Manager 缓存的 github.com 凭据（不会打印令牌内容）

用法示例（先 git push 好对应提交/tag，再执行）：
  python scripts/publish-release.py ^
      --repo wolongqianli/Bifiler ^
      --tag v1.0.5 ^
      --title "Bifiler v1.0.5" ^
      --notes RELEASE_NOTES.md ^
      --apk apk/Bifiler-v1.0.5.apk ^
      --extra-asset SHA256SUMS.txt
"""
import argparse
import hashlib
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

API = "https://api.github.com"
UPLOADS = "https://uploads.github.com"


def get_token():
    for name in ("GH_TOKEN", "GITHUB_TOKEN"):
        val = os.environ.get(name, "").strip()
        if val:
            return val
    env = dict(os.environ, GCM_INTERACTIVE="never", GIT_TERMINAL_PROMPT="0")
    proc = subprocess.run(
        ["git", "credential", "fill"],
        input="protocol=https\nhost=github.com\n\n",
        text=True, capture_output=True, env=env,
    )
    creds = dict(line.split("=", 1) for line in proc.stdout.splitlines() if "=" in line)
    token = creds.get("password", "").strip()
    if not token:
        raise SystemExit("未找到 GitHub 令牌：请先配置 GH_TOKEN 或登录 Git Credential Manager。")
    return token


def request_json(method, url, token, payload=None):
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8") if payload is not None else None
    headers = {
        "Authorization": "Bearer " + token,
        "Accept": "application/vnd.github+json",
        "User-Agent": "Bifiler-Release-Publisher",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if data is not None:
        headers["Content-Type"] = "application/json; charset=utf-8"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            body = resp.read().decode("utf-8")
            return resp.status, json.loads(body) if body else {}
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", errors="replace")[:500]
        raise RuntimeError(f"GitHub API {method} {url} 失败：HTTP {e.code} {detail}") from None


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def guess_mime(path):
    lower = path.lower()
    if lower.endswith(".apk"):
        return "application/vnd.android.package-archive"
    if lower.endswith((".txt", ".md", ".sha256")):
        return "text/plain; charset=utf-8"
    return "application/octet-stream"


def ensure_release(repo, tag, title, body, target_commitish, token):
    try:
        _, rel = request_json("GET", f"{API}/repos/{repo}/releases/tags/{urllib.parse.quote(tag)}", token)
        _, rel = request_json("PATCH", f"{API}/repos/{repo}/releases/{rel['id']}", token, {
            "name": title,
            "body": body,
            "draft": False,
            "prerelease": False,
        })
        return rel
    except RuntimeError as e:
        if "HTTP 404" not in str(e):
            raise
    _, rel = request_json("POST", f"{API}/repos/{repo}/releases", token, {
        "tag_name": tag,
        "target_commitish": target_commitish,
        "name": title,
        "body": body,
        "draft": False,
        "prerelease": False,
    })
    return rel


def upload_asset(repo, release, file_path, token):
    name = os.path.basename(file_path)
    rel_id = release["id"]
    # 若同名附件已存在，先删除以便幂等覆盖
    for old in release.get("assets", []):
        if old.get("name") == name:
            req = urllib.request.Request(
                f"{API}/repos/{repo}/releases/assets/{old['id']}",
                headers={"Authorization": "Bearer " + token, "User-Agent": "Bifiler-Release-Publisher"},
                method="DELETE",
            )
            with urllib.request.urlopen(req, timeout=60):
                pass
    qs = urllib.parse.urlencode({"name": name, "label": name})
    with open(file_path, "rb") as f:
        blob = f.read()
    req = urllib.request.Request(
        f"{UPLOADS}/repos/{repo}/releases/{rel_id}/assets?{qs}",
        data=blob,
        headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "User-Agent": "Bifiler-Release-Publisher",
            "Content-Type": guess_mime(file_path),
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=300) as resp:
        asset = json.loads(resp.read().decode("utf-8"))
    expected = os.path.getsize(file_path)
    if asset.get("state") != "uploaded" or asset.get("size") != expected:
        raise RuntimeError(f"附件上传状态异常：state={asset.get('state')} size={asset.get('size')} expected={expected}")
    return asset


def main():
    ap = argparse.ArgumentParser(description="发布 GitHub Release 并上传 APK 附件")
    ap.add_argument("--repo", required=True, help="owner/repo 格式，例如 wolongqianli/Bifiler")
    ap.add_argument("--tag", required=True, help="Release 标签，例如 v1.0.5")
    ap.add_argument("--title", required=True, help="Release 标题")
    ap.add_argument("--notes", required=True, help="Release 说明 Markdown 文件路径")
    ap.add_argument("--apk", required=True, help="要上传的 APK 文件路径")
    ap.add_argument("--extra-asset", action="append", default=[], help="额外上传的附件（可重复）")
    ap.add_argument("--target", default="main", help="创建 tag 指向的分支/commit（默认 main）")
    args = ap.parse_args()

    token = get_token()

    with open(args.notes, "r", encoding="utf-8") as f:
        notes = f.read()

    release = ensure_release(args.repo, args.tag, args.title, notes, args.target, token)
    files = [args.apk] + args.extra_asset
    for p in files:
        if not os.path.isfile(p):
            raise SystemExit(f"文件不存在：{p}")
        asset = upload_asset(args.repo, release, p, token)
        print(f"已上传：{asset['name']} ({asset['size']} bytes) -> {asset['browser_download_url']}")
        print(f"  SHA-256: {sha256_of(p)}")
    print(f"Release 地址：{release['html_url']}")


if __name__ == "__main__":
    main()
