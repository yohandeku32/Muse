from pathlib import Path
setup=Path('ci/album-smoke.py').read_text().split('tap("Albums")')[0]
exec(setup.split('shell("am start -W')[0])
ids=re.findall(r'_id=(\d+)',shell('content query --uri content://media/external/audio/media --projection _id'))
assert ids
xml='<map><boolean name="full" value="true"/><boolean name="onlineArt" value="false"/>'+''.join(f'<string name="clipcontent://media/external/audio/media/{i}">file:///data/user/0/com.yohandeku.muse/files/mirror.mp4</string>' for i in ids)+'</map>'
sp.run(['adb','shell','-T','run-as com.yohandeku.muse sh -c "cat > shared_prefs/muse.xml"'],input=xml.encode(),check=True)
shell("am start -W -n com.yohandeku.muse/.Main")
tap("Songs")
wait_for("Sort songs")
tap("First fixture")
time.sleep(5)
print(shell('logcat -b crash -d | tail -130'),flush=True)
print(shell('logcat -d -t 300 | grep -E "AndroidRuntime|FATAL|signal|Illegal" || true'),flush=True)
for i in range(2):
    time.sleep(2)
    Path(f'mirror{i}.png').write_bytes(sp.check_output(['adb','exec-out','screencap','-p']))
wait_for("Options")
assert shell("pidof com.yohandeku.muse").strip()
