import os, tempfile
# Every test run gets its own data folder, so tests never touch real voices or projects.
os.environ.setdefault("LOCALSLIDE_HOME", tempfile.mkdtemp(prefix="localslide-test-"))
