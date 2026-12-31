import sys,subprocess
from PIL import Image, ImageDraw, ImageChops,ImageStat
if sys.argv[1]=='prepare':
    import imageio_ffmpeg
    im=Image.new('RGB',(640,640),'#081129')
    draw=ImageDraw.Draw(im)
    draw.ellipse((45,52,595,602),fill='#1769ff')
    draw.rectangle((0,245,640,358),fill='#68e1ff')
    draw.polygon([(250,205),(250,435),(450,320)],fill='#ffffff')
    im.save('art.jpg')
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-f','lavfi','-i','anullsrc','-i','art.jpg','-t','100','-map','0:a','-map','1:v','-c:v','copy','-c:a','libmp3lame','-id3v2_version','3','-metadata','title=Orbit (Night Remix)','-metadata','artist=Muse','-disposition:v','attached_pic','demo.mp3'],check=True)
    im=Image.new('RGB',(640,640),'#c52010')
    ImageDraw.Draw(im).ellipse((55,55,585,585),fill='#ff6928')
    im.save('red.jpg')
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-i','demo.mp3','-i','red.jpg','-map','0:a','-map','1:v','-c','copy','-id3v2_version','3','-metadata','title=Solar','-metadata','album=Solar','-disposition:v','attached_pic','red.mp3'],check=True)
    for bits,fmt in [(16,'s16'),(24,'s32')]:
        subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-f','lavfi','-i','anullsrc=r=44100','-t','70','-c:a','flac','-sample_fmt',fmt,'-metadata','title=Test '+str(bits),str(bits)+'.flac'],check=True)
    quit()

def frame(name):
    return Image.open('captures/'+name+'.png').convert('RGB')
a,b,c,d=map(frame,['ambient','drift','immersive','restored'])
def delta(a,b,region):
    v=sum(ImageStat.Stat(ImageChops.difference(a,b).crop(region)).mean)/3
    print(region,round(v,2))
    return v
# Exclude system bars, progress and track labels.
edge=(5,220,68,690)
center=(250,315,470,535)
assert delta(a,b,edge)>1,'Background did not move'
assert delta(a,b,center)<2,'Cover should stay still'
assert delta(b,c,edge)>10,'Cover did not expand'
assert delta(b,c,center)>5,'Cover crop unchanged'
assert delta(a,d,center)<2,'Square cover did not return'

def track(im):
    rows=[]
    for x in range(60,310):
        ys=[y for y in range(1021,1056) if min(im.getpixel((x,y)))>156]
        if ys: rows.append(sum(ys)/len(ys))
    assert len(rows)>225, 'Seek test did not reach the middle'
    print('Track vertical range',max(rows)-min(rows))
    return max(rows)-min(rows)
assert track(a)>8, 'Active track is flat'
assert track(frame('paused'))<2, 'Paused track is wavy'

rapid=frame('rapid')
print('After three Next presses:',rapid.getpixel((350,350)))
assert rapid.getpixel((350,350))[0]>180 and rapid.getpixel((350,350))[2]<120
assert rapid.getpixel((420,1430))[0]>rapid.getpixel((420,1430))[2]
