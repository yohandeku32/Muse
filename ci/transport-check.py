from pathlib import Path
setup=Path('ci/album-smoke.py').read_text().split('tap("Albums")')[0]
if Path("alac.m4a").exists():
    setup=setup.replace('    dest="/sdcard/Music/"+file','    if i==0: file="alac.m4a"\n    dest="/sdcard/Music/"+file')
exec(setup)
tap("Songs")
wait_for("Sort songs")
tap("First fixture")
wait_for("Options")
package="com.yohandeku.muse"
pid=shell("pidof "+package).strip()
assert pid
def center(label):
    l,t,r,b=map(int,re.findall(r"\d+",wait_for(label).get("bounds")))
    return (l+r)//2,(t+b)//2
if Path("alac.m4a").exists() and "Lyric fixture".encode() in Path("alac.m4a").read_bytes():
    shell("input tap 350 280")
    time.sleep(1)
    wait_for("Lyric fixture")
    snapshot("lyrics")
    assert "Lyric fixture" in " ".join(labels(dump()))
    shell("input keyevent BACK")
    time.sleep(1)
    assert "Lyric fixture" not in " ".join(labels(dump()))
    assert shell("pidof "+package).strip()==pid
play=center("Play / Pause")
prev=center("Previous")
nxt=center("Next")
print("Transport",prev,play,nxt)
def elapsed():
    clock=next(v for v in labels(dump()) if re.fullmatch(r"\d+:\d{2}",v))
    m,s=map(int,clock.split(":"))
    return m*60+s

if Path("app/src/main/res/raw/live.mp4").exists():
    start=elapsed()
    for i in range(8):
        snapshot("ambient"+str(i))
        time.sleep(.49)
    assert elapsed()>start

def burst_check(count,expected_playing):
    shell("; ".join([f"input tap {play[0]} {play[1]}"]*count))
    time.sleep(.8)
    start=elapsed()
    time.sleep(1.65)
    end=elapsed()
    print("Playback check",count,expected_playing,start,end,flush=True)
    assert (end>start if expected_playing else end==start), (count,start,end)
    assert shell("pidof "+package).strip()==pid

for count,playing in [(2,True),(1,False),(2,False),(1,True),(10,True)]:
    burst_check(count,playing)
snapshot("before")
drag=sp.Popen(["adb","shell","input swipe 350 280 350 535 3200"])
for i in range(3):
    time.sleep(.55)
    snapshot("drag"+str(i))
assert drag.wait()==0
time.sleep(1)
wait_for("Options")
# Reverse an unfinished drag without lifting the pointer.
shell("input motionevent DOWN 350 280")
try:
    for i,y in enumerate([330,410,490,410,330]):
        shell(f"input motionevent MOVE 350 {y}")
        time.sleep(.18)
        snapshot("reverse"+str(i))
finally:
    shell("input motionevent UP 350 330")
time.sleep(1)
wait_for("Options")
fall=sp.Popen(["adb","shell","input swipe 350 280 350 1480 3500"])
time.sleep(1.6)
snapshot("midfall")
assert fall.wait()==0
wait_for("Sort songs")
time.sleep(.7)
rise=sp.Popen(["adb","shell","input swipe 235 1320 235 60 3800"])
time.sleep(1.6)
snapshot("midrise")
time.sleep(1.3)
snapshot("rising")
assert rise.wait()==0
wait_for("Options")
for burst in [[play]*30,[nxt,play,prev,play]*8,[nxt,prev]*12]:
    shell("; ".join(f"input tap {x} {y}" for x,y in burst))
    time.sleep(1)
    assert shell("pidof "+package).strip()==pid
    wait_for("Options")
snapshot("after")
assert "FATAL EXCEPTION" not in shell("logcat -b crash -d --pid="+pid)
print("86 transport taps completed in one process")

shell("input keyevent 4")
wait_for("Sort songs")
tap("Settings")
tap("Playback log")
wait_for("Copy log")
report=" ".join(labels(dump()))
assert "TAP play=" in report and "PLAYING" in report
assert "content://" not in report and "First fixture" not in report
if Path("alac.m4a").exists():
    assert "AUDIO decoder=ffmpeg" in report,report[:1500]
    assert "ERROR 4006" not in report
    print("ALAC software playback verified",flush=True)
snapshot("playback-log")
tap("Copy log")
wait_for("Copied")
tap("Refresh")
wait_for("Copy log")
tap("Clear")
tap("Clear log")
assert "No events" in " ".join(labels(dump()))
tap("Close")
wait_for("Sort songs")
print("Playback log copy, refresh, clear passed")

# Change the filesystem without sending a media scan broadcast.
def sync_songs(expected,removed):
    tap("Settings")
    tap("Scan again")
    wait_for(expected,45)
    names=labels(dump())
    assert removed not in names,(removed,names)
    print("Scanner OK",expected,removed,flush=True)

folder="/sdcard/Music/MuseScanner"
shell("mkdir -p "+folder)
src=folder+"/new.mp3"
fixture("added.mp3","Added fixture","Scanner","Test",1)
sp.check_call(["adb","push","added.mp3",src])
sync_songs("Added fixture","Changed fixture")
time.sleep(2)
fixture("added.mp3","Changed fixture","Scanner","Test",1)
sp.check_call(["adb","push","added.mp3",src])
sync_songs("Changed fixture","Added fixture")
shell("mkdir -p /sdcard/Music/Moved; mv "+src+" /sdcard/Music/Moved/new.mp3")
sync_songs("Changed fixture","Added fixture")
time.sleep(2)
tap("Changed fixture")
wait_for("Options")
time.sleep(1)
assert elapsed()>0
shell("input keyevent 4")
wait_for("Sort songs")
shell("rm /sdcard/Music/Moved/new.mp3")
tap("Settings")
tap("Scan again")
for attempt in range(12):
    if "Changed fixture" not in labels(dump()): break
    time.sleep(.5)
else: raise AssertionError("Deleted song still visible")
print("Scanner OK moved playback and deletion",flush=True)

# Only operate on the disposable fixture pushed above to the CI emulator.
if shell("getprop ro.kernel.qemu").strip()=="1":
    first_file="alac.m4a" if Path("alac.m4a").exists() else "fixture0.mp3"
    tap("Settings")
    wait_for("Artists with a photo or logo")
    snapshot("settings")
    tap("Apple artist cache")
    wait_for("Auto-download off")
    tap("Apple artist cache")
    tap("Close settings")
    tap("First fixture")
    wait_for("Options")
    tap("Options")
    snapshot("delete-player")
    tap("Delete from device")
    snapshot("delete-system")
    tap("DENY")
    wait_for("Options")
    assert shell(f"test -f /sdcard/Music/{first_file} && echo exists").strip()=="exists"
    shell("input keyevent 4")
    wait_for("Sort songs")
    tap("Options for Second fixture")
    snapshot("delete-song")
    tap("Delete from device")
    wait_for("fixture1.mp3")
    tap("ALLOW")
    wait_for("Sort songs")
    for _ in range(10):
        if "Second fixture" not in labels(dump()): break
        time.sleep(.5)
    else: raise AssertionError("Deleted fixture still listed")
    assert shell(f"test ! -f /sdcard/Music/fixture1.mp3 && test -f /sdcard/Music/{first_file} && echo ok").strip()=="ok"
    print("Artist cache toggle, system cancellation and single-file deletion passed")

tap("Settings")
tap("Light")
snapshot("settings-light")
tap("Close settings")
snapshot("songs-light")
shell("am force-stop "+package)
shell("am start -W -n "+package+"/.Main")
wait_for("Settings")
def header_brightness():
    raw=sp.check_output(["adb","exec-out","screencap"])
    w,h,fmt=struct.unpack_from("<III",raw)
    assert fmt in (1,2),fmt
    # Sample the gap below the settings icon, clear of the greeting and filter chips.
    start=len(raw)-w*h*4
    values=[raw[start+4*(y*w+x)+c] for y in range(178,198,4)
            for x in range(w*3//4,w*9//10,5) for c in range(3)]
    return sum(values)/len(values)
def wait_header(predicate):
    import time
    for _ in range(12):
        value=header_brightness()
        print("Header brightness",value,flush=True)
        if predicate(value): return True
        time.sleep(.25)
    return False
snapshot("home-light")
assert wait_header(lambda value:value>210)
tap("Settings")
wait_for("Light")
tap("Dark")
snapshot("settings-dark")
tap("Close settings")
snapshot("home-dark")
assert wait_header(lambda value:value<50)
