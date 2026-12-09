from yt_dlp import YoutubeDL

def get_video_info(video_id):
    url = f"https://www.youtube.com/watch?v={video_id}"

    ydl_opts = {
        "quiet": True,
        "skip_download": True,
        # 'best' fallback covers HLS if MP4 not available
        "format": "best[ext=mp4]/bestvideo+bestaudio/best",
    }

    with YoutubeDL(ydl_opts) as ydl:
        info = ydl.extract_info(url, download=False)

    streams = []
    for f in info.get("formats", []):
        url = f.get("url")
        if not url:
            continue

        # ExoPlayer supports mp4 and HLS (m3u8)
        ext = f.get("ext", "")
        if ext in ("mp4", "m4a") or "m3u8" in url:
            streams.append({
                "format_id": f.get("format_id"),
                "resolution": f.get("resolution") or f"{f.get('height', '?')}p",
                "ext": ext,
                "url": url,
            })

    # fallback: top-level streaming URL
    if not streams and "url" in info:
        streams.append({
            "format_id": "default",
            "resolution": "auto",
            "ext": info.get("ext", "mp4"),
            "url": info["url"]
        })

    return {
        "title": info.get("title"),
        "uploader": info.get("uploader"),
        "streams": streams
    }
