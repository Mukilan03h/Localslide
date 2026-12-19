"""Turn script text into speakable text and short chunks."""
import re
from num2words import num2words
SPOKEN = [("std::", ""), ("#include", "include"), ("->", " arrow "), ("<<", " output operator "), (">>", " input operator "),
  ("<=", " less than or equal to "), (">=", " greater than or equal to "), ("==", " is equal to "), ("!=", " is not equal to "),
  ("&&", " and "), ("||", " or "), ("++", " plus plus "), ("--", " minus minus "), ("%", " percent "), ("\u20b9", " rupees "), ("&", " and ")]
WORDS = {"cout": "see out", "cin": "see in", "endl": "end line", "iostream": "I O stream", "int": "int", "nullptr": "null pointer"}

def speakable(t, custom=None):
    for k, v in (custom or {}).items():
        t = re.sub(rf"(?<!\w){re.escape(k)}(?!\w)", lambda _: v, t, flags=re.I)
    t = re.sub(r"https?://\S+", "the link on the slide", t)
    t = re.sub(r"\bC\+\+", "C plus plus", t)
    for a, b in SPOKEN: t = t.replace(a, b)
    for k, v in WORDS.items(): t = re.sub(rf"\b{k}\b", v, t)
    t = re.sub(r"(?<=\d),(?=\d{2,3}\b)", "", t)
    t = re.sub(r"\d+(\.\d+)?", lambda m: num2words(float(m[0]) if "." in m[0] else int(m[0])), t)
    t = re.sub(r"[*_`#{}\[\]<>|\\~^=/;]", " ", t)
    t = re.sub(r"[^\x00-\x7f\u2018\u2019\u201c\u201d\u2013\u2014\u2026\u00c0-\u024f]", " ", t)
    return re.sub(r"\s+([,.!?:])", r"\1", re.sub(r"\s+", " ", t)).strip()

def chunks(t, limit=240):
    out = []
    for s in re.split(r"(?<=[.!?])\s+", t.strip()):
        while len(s) > limit:
            cut = max(s.rfind(c, 0, limit) for c in (", ", "; ", ": "))
            cut = cut + 1 if cut > 60 else (s.rfind(" ", 0, limit) if " " in s[:limit] else limit)
            out.append(s[:cut].strip()); s = s[cut:].strip()
        if out and len(out[-1]) + len(s) + 1 <= limit * .75: out[-1] += " " + s
        elif s: out.append(s)
    return [c for c in out if re.search(r"\w", c)]
