import zipfile, copy
import numpy as np, pytest
from lxml import etree
from pptx import Presentation
from pptx.oxml.ns import qn
from pptx.util import Inches
from localslide import audio as A, check, deck, speech, video

CODE = '#include <iostream>\nusing namespace std;\nint main() {\n  int marks = 35;\n  if (marks >= 40) { cout << "Pass"; }\n  else { cout << "Fail"; }\n}'
CLICK = '<p:timing xmlns:p="%s"><p:tnLst><p:par><p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot"><p:childTnLst><p:seq concurrent="1" nextAc="seek"><p:cTn id="2" dur="indefinite" nodeType="mainSeq"><p:childTnLst><p:par><p:cTn id="3" fill="hold"><p:stCondLst><p:cond delay="indefinite"/></p:stCondLst><p:childTnLst><p:par><p:cTn id="4" fill="hold"><p:stCondLst><p:cond delay="0"/></p:stCondLst><p:childTnLst><p:par><p:cTn id="5" presetID="1" presetClass="entr" presetSubtype="0" fill="hold" nodeType="clickEffect"><p:stCondLst><p:cond delay="0"/></p:stCondLst><p:childTnLst><p:set><p:cBhvr><p:cTn id="6" dur="1" fill="hold"/><p:tgtEl><p:spTgt spid="2"/></p:tgtEl><p:attrNameLst><p:attrName>style.visibility</p:attrName></p:attrNameLst></p:cBhvr><p:to><p:strVal val="visible"/></p:to></p:set></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:seq></p:childTnLst></p:cTn></p:par></p:tnLst></p:timing>' % deck.P

def fixture(p):
    deck.create("Decisions in C++", [dict(title="If else", bullets=["One branch runs", "The other is skipped"], code=CODE), dict(title="Hidden", bullets=["x", "y"], code=""),
        dict(title="Recap", bullets=["Check the condition", "Follow one path"], code=""), dict(title="Silent", bullets=["no", "script"], code="")], p)
    prs = Presentation(str(p)); s = list(prs.slides)
    s[2]._element.set("show", "0"); s[1].notes_slide.notes_text_frame.text = "My own notes."
    t = etree.SubElement(s[3]._element, qn("p:transition")); t.set("spd", "slow"); etree.SubElement(t, qn("p:fade")); s[3]._element.append(etree.fromstring(CLICK))
    prs.save(str(p)); return p

def clip(p, secs):
    A.save(p.with_suffix(".wav"), (.1 * np.sin(np.arange(int(secs * 24000)) / 20)).astype(np.float32)); A.run_ffmpeg("-i", p.with_suffix(".wav"), "-c:a", "aac", "-ar", 48000, p); return dict(file=p, seconds=len(A.load(p)) / 24000)

def test_everything(tmp_path):
    src = fixture(tmp_path / "\u0939\u093f\u0902\u0926\u0940 deck.pptx"); info = deck.read(src)
    assert info[2]["hidden"] and info[1]["notes"] == "My own notes." and "click" in info[3]["warn"][0]
    clips = {n: dict(clip(tmp_path / f"{n}.m4a", s), script=f"Script {n}\nline two") for n, s in ((1, 1.2), (2, 2.5), (4, 1.7))}
    before = src.read_bytes(); out = tmp_path / "o.pptx"; shown = deck.narrate(src, out, clips)
    assert src.read_bytes() == before and list(shown) == [1, 2, 4, 5] and shown[5] == 5
    bad, _ = check.deck(out, {n: c["script"] for n, c in clips.items()}, src); assert bad == []
    with zipfile.ZipFile(out) as z:
        assert z.testzip() is None and len(z.namelist()) == len(set(z.namelist())); ct = z.read("[Content_Types].xml").decode(); assert "audio/mp4" in ct
        for n in z.namelist():
            if n.endswith((".xml", ".rels")): etree.fromstring(z.read(n))
        order = ["cSld", "clrMapOvr", "transition", "timing", "extLst"]
        for i in (1, 2, 4, 5):
            tags = [etree.QName(c).localname for c in etree.fromstring(z.read(f"ppt/slides/slide{i}.xml"))]; assert tags == sorted(tags, key=order.index)
    x = list(Presentation(str(out)).slides)[3]._element; ids = x.xpath(".//p:cTn/@id"); assert len(ids) == len(set(ids)) and x.find(".//" + qn("p:fade")) is not None and x.xpath('.//p:cTn[@nodeType="clickEffect"]')
    again = tmp_path / "again.pptx"; deck.narrate(out, again, clips); assert check.deck(again, {n: c["script"] for n, c in clips.items()}, src)[0] == []
    how = video.render(out, tmp_path / "img", list(shown), 5); mp4 = tmp_path / "v.mp4"; video.build(tmp_path / "img", clips, shown, mp4); assert check.video(mp4, shown)[0] == []
    a = A.load(mp4); t = 0   # sound starts where each slide starts
    for n, s in shown.items():
        seg = a[int(t * 24000):int((t + s) * 24000)]; on = np.abs(seg) > .03; 
        if n in clips: assert np.argmax(on) / 24000 < .06 and abs(np.where(on)[0][-1] / 24000 - clips[n]["seconds"]) < .1
        else: assert not on[int(.05 * 24000):].any()
        t += s

def test_checks_catch_damage(tmp_path):
    src = fixture(tmp_path / "d.pptx"); c = {1: dict(clip(tmp_path / "1.m4a", 2), script="a")}; out = tmp_path / "o.pptx"; deck.narrate(src, out, c)
    prs = Presentation(str(out)); next(prs.slides[0]._element.iter(qn("p:transition"))).set("advTm", "900"); prs.save(str(out))
    assert any("timing" in b for b in check.deck(out, {1: "a"}, src)[0])

@pytest.mark.parametrize("data,msg", [(b"\xd0\xcf\x11\xe0aaaaaaaa", "password"), (b"hello", "damaged"), (b"", "damaged")])
def test_bad_files(tmp_path, data, msg):
    p = tmp_path / "x.pptx"; p.write_bytes(data)
    with pytest.raises(RuntimeError, match=msg): deck.open_deck(p)
def test_wrong_type(tmp_path):
    with pytest.raises(RuntimeError, match="Save the file"): deck.open_deck(tmp_path / "x.ppt")

def test_speech():
    assert speech.speakable("C++ 1,00,000 \U0001F600") == "C plus plus one hundred thousand"
    assert all(len(c) <= 240 for c in speech.chunks("word " * 400)) and " ".join(speech.chunks("word " * 400)).count("word") == 400
    assert A.word_errors("see out prints 35", "cout prints thirty-five") == 0 and A.word_errors("a b c d", "a b") == .5

def test_run_cpp():
    from localslide import write
    import shutil
    if shutil.which("g++"): assert write.run_cpp("Example\n" + CODE) == "Fail"
    assert write.run_cpp(CODE.replace('cout << "Fail"', 'system("ls")')) is None

def test_pauses():
    t = (.2 * np.sin(np.arange(24000) / 10)).astype(np.float32); z = lambda s: np.zeros(int(s * 24000), np.float32)
    out = A.tighten(np.concatenate([t, z(.8), t, z(.1), t]), .22); assert abs(len(out) / 24000 - 3.32) < .03 and abs((out ** 2).sum() / (3 * (t ** 2).sum()) - 1) < .01
