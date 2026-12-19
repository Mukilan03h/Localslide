"""Start LocalSlide: python run.py [--port 7860] [--no-browser]"""
import argparse, os, threading, webbrowser
os.environ.setdefault("HF_HUB_DISABLE_TELEMETRY", "1")

if __name__ == "__main__":
    ap = argparse.ArgumentParser(); ap.add_argument("--port", type=int, default=7860); ap.add_argument("--no-browser", action="store_true")
    a = ap.parse_args()
    import uvicorn
    from localslide.api import app
    url = f"http://127.0.0.1:{a.port}"
    if not a.no_browser: threading.Timer(1.5, lambda: webbrowser.open(url)).start()
    print(f"LocalSlide is running at {url}  (only this computer can open it)")
    uvicorn.run(app, host="127.0.0.1", port=a.port, log_level="warning")
