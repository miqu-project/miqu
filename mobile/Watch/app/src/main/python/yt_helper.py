from yt_dlp import YoutubeDL

def get_playable_streams(video_id: str):
    url = f"https://www.youtube.com/watch?v={video_id}"
    ydl_opts = {
        "quiet": True,
        "skip_download": True,
        "forcejson": True,
    }

    with YoutubeDL(ydl_opts) as ydl:
        info = ydl.extract_info(url, download=False)
        formats = info.get("formats", [])

        playable_streams = []

        for f in formats:
            ext = f.get("ext", "unknown")
            vcodec = f.get("vcodec", "none")
            acodec = f.get("acodec", "none")
            format_id = f.get("format_id", "unknown")
            stream_url = f.get("url", "")

            # Skip non-media formats like storyboards
            if ext == "mhtml" or not stream_url:
                continue

            # Include playable streams
            if vcodec != "none" or acodec != "none":
                playable_streams.append({
                    "format_id": format_id,
                    "ext": ext,
                    "vcodec": vcodec,
                    "acodec": acodec,
                    "height": f.get("height", 0),
                    "url": stream_url
                })
                print(f"[Playable] {format_id} | {ext} | {vcodec} | {acodec} | {stream_url}")

        # Sort best → worst by height
        playable_streams.sort(key=lambda x: x.get("height", 0), reverse=True)
        return playable_streams
