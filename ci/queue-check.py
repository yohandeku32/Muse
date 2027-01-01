from pathlib import Path
# Generate only silent local fixtures. The production app resolves the two public artist names.
source=Path("ci/album-smoke.py").read_text().split('tap("Albums")')[0]
exec(compile(source.replace("Muse Test","Armin van Buuren").replace("Sample Artist","Hindia"),"silent-fixtures","exec"))
wait_for("Recommendations")
tap("Artists")
wait_for("Armin van Buuren")
wait_for("Hindia")
time.sleep(9)
snapshot("artists")
for index,name in enumerate(["Armin van Buuren","Hindia"]):
    rows=[n for n in dump().iter("node") if n.get("text")=="2 songs"]
    assert len(rows)==2
    l,t,r,b=map(int,re.findall(r"\d+",rows[index].get("bounds")))
    shell(f"input tap {(l+r)//2} {(t+b)//2}")
    wait_for("Artist options")
    wait_for("Shuffle artist")
    time.sleep(8)
    snapshot(f"profile{index}")
    tap("Artist options")
    wait_for("Use Apple Music photo")
    print(name,"Apple wordmark available:", "View on Apple Music" in labels(dump()))
    shell("input keyevent 4")
    time.sleep(1)
    if index==0:
        tap("Back")
        wait_for("Hindia")
tap("Play")
wait_for("Options")
time.sleep(3)
assert "PLAYING" in shell("dumpsys media_session")
def queue_y():
    node=wait_for("Up Next")
    l,t,r,b=map(int,re.findall(r"\d+",node.get("bounds")))
    return (t+b)//2
y=queue_y()
snapshot("collapsed")
shell(f"input swipe 150 {y} 150 {y//3} 500")
time.sleep(2)
top=queue_y()
snapshot("expanded")
assert top < y*.8,(top,y)
shell(f"input swipe 150 {top} 150 {y} 500")
time.sleep(2)
assert abs(queue_y()-y)<10
snapshot("returned")
shell("input swipe 350 260 350 1480 550")
time.sleep(2)
wait_for("Artist options")
assert "FATAL EXCEPTION" not in shell("logcat -d -b crash")
print("Artist navigation, playback and collapse passed")
