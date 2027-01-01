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
    shell("uiautomator dump /sdcard/ui.xml")
    return ET.fromstring(shell("cat /sdcard/ui.xml"))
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
    time.sleep(1.5)
    file=f"fixture{i}.mp3"
    fixture(file,title,album,artist,track)
    dest="/sdcard/Music/"+file
    sp.check_call(["adb","push",file,dest])
    shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://"+dest)
time.sleep(5)
shell("am start -W -n com.yohandeku.muse/.Main")
wait_for("Recommendations")
tap("Songs")
wait_for("Sort songs")
def verify(order):
    time.sleep(.8)
    rows=[x.split()[2] for x in labels(dump()) if x.startswith("Options for ")]
    print(rows)
    assert rows==order.split(),rows
verify("First Fourth Second Third")
tap("Sort songs")
wait_for("Newest added")
snapshot("sort")
tap("Oldest added")
verify("First Second Third Fourth")
tap("Sort songs")
tap("Title Z–A")
verify("Third Second Fourth First")
tap("Sort songs")
tap("Newest added")
verify("Fourth Third Second First")
shell("am force-stop com.yohandeku.muse")
shell("am start -W -n com.yohandeku.muse/.Main")
wait_for("Recommendations")
tap("Songs")
wait_for("Sort songs")
verify("Fourth Third Second First")
snapshot("newest")
tap("Fourth fixture")
wait_for("Options")
time.sleep(2)
assert "PLAYING" in shell("dumpsys media_session")
tap("Next")
time.sleep(2)
wait_for("Third fixture")
snapshot("next")
assert "FATAL EXCEPTION" not in shell("logcat -d -b crash")
print("Songs sorting, persistence and playback order passed")
