from pathlib import Path
import base64, zlib
# Synthetic silent AVC clip with a pulsing square.
Path("MotionTest.mp4").write_bytes(zlib.decompress(base64.b64decode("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")))
smoke=Path("ci/album-smoke.py").read_text()
checks='''
dest="/sdcard/Download/MotionTest.mp4"
sp.check_call(["adb","push","MotionTest.mp4",dest])
shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://"+dest)
wait_for("Recommendations")
tap("Artists")
wait_for("Sample Artist")
wait_for("Muse Test")
assert labels(dump()).count("2 songs")==2
snapshot("artists")
tap("Muse Test")
wait_for("Choose photo")
wait_for("Options for First fixture")
snapshot("artist-detail")
tap("Options for First fixture")
tap("More")
tap("Choose artwork video")
time.sleep(3)
root=dump()
print("Picker",labels(root))
clip=next((n for n in root.iter("node") if n.get("text")=="MotionTest.mp4"),None)
if clip is None:
    raise AssertionError("Video file unavailable")
else:
    l,t,r,b=map(int,re.findall(r"[0-9]+",clip.get("bounds")))
    shell(f"input tap {(l+r)//2} {(t+b)//2}")
    print("Selected motion test clip")
time.sleep(2)
wait_for("Choose photo")
tap("First fixture")
time.sleep(3)
wait_for("Options")
snapshot("before-collapse")
shell("input swipe 350 260 350 1480 550")
time.sleep(2)
wait_for("Artists")
wait_for("Choose photo")
snapshot("after-collapse")
assert "PLAYING" in shell("dumpsys media_session")
tap("Back")
wait_for("Sample Artist")
print("Artist grouping, detail, playback and collapse passed")
'''
exec(compile(smoke.replace('tap("Albums")',checks+'\ntap("Albums")',1),"artist-check","exec"))
