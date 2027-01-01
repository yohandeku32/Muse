"""Exercise the Albums tab with original silent media, never relying on network artwork."""
import subprocess as sp
import base64, zlib, struct
import time
import re
import xml.etree.ElementTree as ET
from pathlib import Path

def shell(cmd):
    return sp.check_output(["adb","shell",cmd],text=True)
def dump():
    for attempt in range(5):
        shell("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        try:
            return ET.fromstring(shell("cat /sdcard/ui.xml"))
        except (sp.CalledProcessError, ET.ParseError):
            if attempt==4: raise
            time.sleep(.5)
def labels(root):
    return [v for n in root.iter("node") for v in (n.get("text"),n.get("content-desc")) if v]
def wait_for(label,timeout=30):
    deadline=time.monotonic()+timeout
    while time.monotonic()<deadline:
        root=dump()
        for n in root.iter("node"):
            if label in (n.get("text"),n.get("content-desc")):
                return n
        time.sleep(.5)
    snapshot("failure")
    raise AssertionError(f"Missing {label}: {labels(root)}")
def tap(label):
    n=wait_for(label)
    l,t,r,b=map(int,re.findall(r"\d+",n.get("bounds")))
    shell(f"input tap {(l+r)//2} {(t+b)//2}")
    time.sleep(.6)
def snapshot(name):
    Path("album-captures").mkdir(exist_ok=True)
    with open("album-captures/"+name+".png","wb") as f:
        sp.check_call(["adb","exec-out","screencap","-p"],stdout=f)

# Original 90-second silent MP3 frames, compressed to keep CI independent of ffmpeg.
SILENCE=zlib.decompress(base64.b64decode("eNrtzrEJgDAUBNAP7iMRJ7AQUmiZbRzPjRwgRtAR1OZdcQdXvXrkPSK63CqWaZ1LKdeM/ZBS+T61ebbHc388PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDw8PDzvef7MCfSrCtc="))
def fixture(path,title,album,artist,track):
    frames=b""
    for key,value in [("TIT2",title),("TALB",album),("TPE1",artist),("TPE2",artist),("TRCK",str(track))]:
        body=b"\0"+value.encode("latin1")
        frames+=key.encode("ascii")+struct.pack(">I",len(body))+b"\0\0"+body
    n=len(frames)
    size=bytes((n>>shift)&127 for shift in (21,14,7,0))
    Path(path).write_bytes(b"ID3\x03\x00\x00"+size+frames+SILENCE)
shell("wm size 720x1560; wm density 320")
shell("mkdir -p /sdcard/Music")
for i,(title,album,artist,track) in enumerate([
        ("First fixture","Alpha Album","Muse Test",1),
        ("Second fixture","Alpha Album","Muse Test",2),
        ("Third fixture","Beta Album","Sample Artist",1),
        ("Fourth fixture","Gamma Album","Sample Artist",1)]):
    file=f"fixture{i}.mp3"
    fixture(file,title,album,artist,track)
    dest="/sdcard/Music/"+file
    sp.check_call(["adb","push",file,dest])
    shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://"+dest)
time.sleep(5)
shell("am start -W -n com.yohandeku.muse/.Main")
tap("Albums")
wait_for("3 Albums")
wait_for("Alpha Album")
wait_for("Beta Album")
wait_for("Gamma Album")
# Mini-player may display one fixture; individual tracks must not fill the library.
assert len([x for x in labels(dump()) if x in ("First fixture","Second fixture","Third fixture","Fourth fixture")])<=1
snapshot("editorial")
tap("List view")
wait_for("Muse Test · 2 songs")
snapshot("list")
tap("Grid view")
tap("Sort albums")
tap("Z–A")
wait_for("Gamma Album")
tap("Sort albums")
tap("A–Z")
tap("Alpha Album")
wait_for("2 songs")
wait_for("First fixture")
wait_for("Second fixture")
snapshot("album-detail")
tap("Back")
wait_for("3 Albums")
tap("Alpha Album")
tap("Options for Second fixture")
wait_for("Play Next")
shell("input keyevent 4")
wait_for("Play album")
tap("Play album")
deadline=time.monotonic()+18
while time.monotonic()<deadline:
    session=shell("dumpsys media_session")
    if re.search(r"state=(?:PLAYING|3\b)",session): break
    time.sleep(1)
else:
    print(session)
    print(labels(dump()))
    snapshot("playback-failure")
    raise AssertionError("Album playback did not start")
print("Playback state:",next((line.strip() for line in session.splitlines() if re.search(r"state=(?:PLAYING|3\b)",line)),"playing"))
snapshot("album-playback")
assert "FATAL EXCEPTION" not in shell("logcat -d -b crash")
print("Album grouping, sorting, grid/list, detail, options and playback passed")
