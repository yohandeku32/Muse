from pathlib import Path
exec(Path('ci/album-smoke.py').read_text().split('tap("Albums")')[0])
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
play=center("Play / Pause")
prev=center("Previous")
nxt=center("Next")
print("Transport",prev,play,nxt)
snapshot("before")
drag=sp.Popen(["adb","shell","input swipe 350 280 350 535 3200"])
for i in range(3):
    time.sleep(.55)
    snapshot("drag"+str(i))
assert drag.wait()==0
time.sleep(1)
wait_for("Options")
for burst in [[play]*30,[nxt,play,prev,play]*8,[nxt,prev]*12]:
    shell("; ".join(f"input tap {x} {y}" for x,y in burst))
    time.sleep(1)
    assert shell("pidof "+package).strip()==pid
    wait_for("Options")
snapshot("after")
assert "FATAL EXCEPTION" not in shell("logcat -b crash -d --pid="+pid)
print("86 transport taps completed in one process")
