import os, shutil, subprocess, sys, tempfile
from pathlib import Path
from . import audio as A
FPS, W, H = 25, 1920, 1080

def _soffice():
    for p in (shutil.which("soffice"), shutil.which("libreoffice"), r"C:\Program Files\LibreOffice\program\soffice.exe", r"C:\Program Files (x86)\LibreOffice\program\soffice.exe", "/Applications/LibreOffice.app/Contents/MacOS/soffice"):
        if p and os.path.exists(p): return p

def _powerpoint(deck, out, nums):
    import pythoncom, win32com.client
    pythoncom.CoInitialize(); app = win32com.client.DispatchEx("PowerPoint.Application"); d = None
    try:
        d = app.Presentations.Open(str(Path(deck).resolve()), ReadOnly=True, WithWindow=False); r = d.PageSetup.SlideHeight / d.PageSetup.SlideWidth
        for n in nums: d.Slides(n).Export(str((out / f"{n}.png").resolve()), "PNG", W, round(W * r))
    finally:
        if d: d.Close()
        if app.Presentations.Count == 0: app.Quit()

def render(deck, out, nums, total):
    """PNG per visible slide, from PowerPoint when installed, otherwise LibreOffice."""
    out.mkdir(parents=True, exist_ok=True)
    if sys.platform == "win32":
        try: _powerpoint(deck, out, nums); return "PowerPoint"
        except Exception as e: print("PowerPoint export unavailable:", e)
    so = _soffice()
    if not so: raise RuntimeError("To make the MP4, install LibreOffice (free) or PowerPoint. The narrated PowerPoint is already finished.")
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); shutil.copy(deck, t / "deck.pptx")
        subprocess.run([so, f"-env:UserInstallation={(t / 'profile').as_uri()}", "--headless", "--convert-to", "pdf", "--outdir", str(t), str(t / "deck.pptx")], capture_output=True, timeout=600)
        if not (t / "deck.pdf").exists(): raise RuntimeError("LibreOffice could not draw the slides.")
        import pypdfium2
        pdf = pypdfium2.PdfDocument(str(t / "deck.pdf")); k = len(pdf)
        if k == len(nums): pages = dict(zip(nums, range(k)))
        elif k == total: pages = {n: n - 1 for n in nums}
        else: pdf.close(); raise RuntimeError(f"LibreOffice drew {k} pages for {len(nums)} slides, so the video was stopped to avoid wrong slides.")
        for n, p in pages.items():
            pg = pdf[p]; pg.render(scale=W / pg.get_width()).to_pil().resize((W, round(W * pg.get_height() / pg.get_width() / 2) * 2)).save(out / f"{n}.png")
        pdf.close()
    return "LibreOffice"

def build(images, clips, shown, dst, title=""):
    """One continuous audio track, so sync cannot drift from slide to slide."""
    import numpy as np
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); track, end, prev, lst = [], 0.0, 0, []
        for n, secs in shown.items():
            size = round((end + secs) * 24000) - round(end * 24000); buf = np.zeros(size, np.float32)
            if n in clips: a = A.load(clips[n]["file"]); buf[:min(size, len(a))] = a[:size]
            track.append(buf); end += secs; stop = round(end * FPS)
            A.run_ffmpeg("-loop", 1, "-framerate", FPS, "-i", images / f"{n}.png", "-frames:v", stop - prev, "-vf", f"scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2:black,format=yuv420p", "-c:v", "libx264", "-preset", "veryfast", "-tune", "stillimage", "-crf", 20, t / f"{n}.mp4")
            lst.append(f"file '{n}.mp4'"); prev = stop
        A.save(t / "a.wav", np.concatenate(track)); (t / "l.txt").write_text("\n".join(lst), "utf8")
        A.run_ffmpeg("-f", "concat", "-safe", 0, "-i", t / "l.txt", "-i", t / "a.wav", "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "aac", "-b:a", "160k", "-ar", 48000, "-metadata", f"title={title}", "-metadata", "comment=AI-generated narration", "-movflags", "+faststart", dst)
