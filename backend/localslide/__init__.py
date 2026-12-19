import os
from pathlib import Path
HOME = Path(os.environ.get("LOCALSLIDE_HOME", Path(__file__).resolve().parent.parent / "data"))
MODELS, VOICES, PROJECTS = HOME / "models", HOME / "voices", HOME / "projects"
for _d in (MODELS, VOICES, PROJECTS):
    _d.mkdir(parents=True, exist_ok=True)
THREADS = max(1, min(8, (os.cpu_count() or 2)))
__version__ = "1.0.0"
