"""Exercise both dock states with enough silent tracks to scroll."""
from pathlib import Path
exec(Path("ci/album-smoke.py").read_text().split("for i,(title,album")[0])
package="com.yohandeku.muse"
shell("am force-stop "+package)
for i in range(24):
    fixture("scroll.mp3","Scroll %02d"%i,"Scroll","Muse Test",i+1)
    dest=f"/sdcard/Music/scroll{i}.mp3"
    sp.check_call(["adb","push","scroll.mp3",dest])
    shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://"+dest)
time.sleep(5)
shell("am start -W -n "+package+"/.Main")
tap("Songs")
wait_for("Sort songs")
wait_for("Play / Pause")
snapshot("expanded")
shell("dumpsys gfxinfo "+package+" reset")
for i in range(2):
    shell("input swipe 340 1080 340 380 460")
    time.sleep(1)
    wait_for("Sort songs")
    assert "Play / Pause" not in labels(dump())
    snapshot(f"compact{i}")
    shell("input swipe 340 380 340 1080 460")
    wait_for("Play / Pause")
    snapshot(f"restored{i}")
print(shell("dumpsys gfxinfo "+package).split("View hierarchy:")[0][:1600])
shell("input swipe 340 1080 340 380 460")
time.sleep(1)
bar=wait_for("Search")
l,t,r,b=map(int,re.findall(r"\d+",bar.get("bounds")))
shell(f"input tap 636 {(t+b)//2}")
wait_for("Options")
snapshot("opened")
