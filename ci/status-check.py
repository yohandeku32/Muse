from pathlib import Path
# Generate only silent local fixtures. The production app resolves the two public artist names.
source=Path("ci/album-smoke.py").read_text().split('tap("Albums")')[0]
exec(compile(source.replace("Muse Test","Armin van Buuren").replace("Sample Artist","Hindia"),"silent-fixtures","exec"))
wait_for("Recommendations")
def check(name,visible):
    time.sleep(1.5)
    snapshot(name)
    data=shell("dumpsys window displays")
    lines=[l for l in data.splitlines() if "type=statusBars" in l and "visible=" in l]
    print(name,lines[:2])
    if lines:
        assert ("visible=true" in lines[0])==visible,name
tap("Songs")
wait_for("Sort songs")
check("mini",True)
tap("First fixture")
wait_for("Options")
check("full",False)
tap("Options")
wait_for("Go to Album")
shell("input keyevent 4")
wait_for("Options")
check("returned",False)
shell("input swipe 350 260 350 1480 550")
wait_for("Sort songs")
check("swipe",True)
shell("input tap 235 1320")
wait_for("Options")
check("reopened",False)
shell("input keyevent 4")
wait_for("Sort songs")
check("back",True)
