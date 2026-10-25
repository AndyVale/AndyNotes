#!/usr/bin/env python3
"""Independent pypdf + Poppler check of actual Android backend exports.

Input is the cache/pdf-proof directory pulled from the disposable test APK.
Never substitutes a Python rewrite for a device-generated PDF.
"""
import argparse
from hashlib import sha256
import json
import re
from pathlib import Path
import subprocess
import tempfile

from PIL import Image, ImageChops, ImageDraw
from pypdf import PdfReader

ROOT = Path(__file__).resolve().parent


def assert_structure(name, source, output, expected, annotations=False):
    assert len(source.pages) == len(output.pages) == len(expected['pages']), name
    for i, (before, after, spec) in enumerate(zip(source.pages, output.pages, expected['pages'])):
        for first, second in [(before.mediabox, after.mediabox), (before.cropbox, after.cropbox)]:
            assert all(abs(float(a)-float(b)) < 0.0001 for a,b in zip(first,second)), (name,i,'box')
        assert before.rotation == after.rotation == spec['rotation'], (name,i,'rotation')
        assert before.user_unit == after.user_unit == spec['user_unit'], (name,i,'UserUnit')
        assert before.extract_text() == after.extract_text(), (name,i,'text changed')
        assert before.get_contents().get_data() in after.get_contents().get_data(), (name,i,'original content changed')
        assert len(before.images) == len(after.images), (name,i,'unexpected rasterization')
        ba, aa = before.get('/Annots',[]), after.get('/Annots',[])
        if annotations:
            assert len(aa)==len(ba)+1,(name,i,'annotation count')
            added=aa[-1].get_object()
            assert added['/Subtype']=='/Stamp' and int(added['/F']) & 4 and added['/AP']['/N'], (name,i,'printable vector overlay')
            for a,b in zip(ba,aa):
                a,b=a.get_object(),b.get_object()
                assert a['/Subtype']==b['/Subtype'] and a['/Rect']==b['/Rect'], (name,i,'static annotation')
        else:
            assert len(aa)==0,(name,i,'viewing export must bake static appearances')
        forms=after['/Resources'].get('/XObject',{})
        new=[f.get_object() for k,f in forms.items() if str(k).startswith('/NoteInk')]
        assert len(new)==1 and new[0]['/Subtype']=='/Form', (name,i,'vector overlay')
        contents=new[0].get_data()
        assert b' f' in contents and b' Do' not in contents, (name,i,'ink must be filled paths')


def render(tool, source, prefix, hide_annotations=False, scale_to=1000):
    subprocess.run([tool,*(['-hide-annotations'] if hide_annotations else []),'-cropbox','-scale-to',str(scale_to),'-png',str(source),str(prefix)],
                   check=True,stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
    return sorted(prefix.parent.glob(prefix.name+'-*.png'))



def assert_intersection_export(path, reference, tool, prefix):
    reader=PdfReader(path,strict=True)
    assert len(reader.pages)==1 and tuple(float(x) for x in reader.pages[0].mediabox)==(0,0,220,220)
    seen=set()
    streams=[]
    def inspect(obj):
        obj=obj.get_object() if hasattr(obj,'get_object') else obj
        if id(obj) in seen:
            return
        seen.add(id(obj))
        if hasattr(obj,'get_data'):
            streams.append(obj.get_data())
        if isinstance(obj,dict):
            for value in obj.values():
                inspect(value)
        elif isinstance(obj,list):
            for value in obj:
                inspect(value)
    inspect(reader.pages[0])
    assert any(re.search(rb'(?:^|\s)f(?:\s|$)',stream) for stream in streams), 'missing winding-filled ink'
    assert not any(re.search(rb'(?:^|\s)f\*(?:\s|$)',stream) for stream in streams), 'even-odd ink regression'
    actual=Image.open(render(tool,path,prefix,scale_to=440)[0]).convert('RGB')
    assert actual.size==reference.size==(440,440)
    def blue(image,x,y):
        r,g,b=image.getpixel((x,y))
        return r<60 and g<100 and b>100
    missing=0
    for y in range(2,438):
        for x in range(2,438):
            if blue(reference,x,y) and all(blue(reference,x+dx,y+dy) for dy in range(-1,2) for dx in range(-1,2)):
                missing+=not blue(actual,x,y)
    assert missing==0,(path.name,'missing SDK interior pixels',missing)
    for point in [(140,220),(300,220)]:
        assert min(reference.getpixel(point))>245 and min(actual.getpixel(point))>245, 'genuine counter filled'


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('proof_directory',type=Path)
    parser.add_argument('--pdftoppm',default='pdftoppm')
    args=parser.parse_args()
    manifest=json.loads((ROOT/'manifest.json').read_text())
    results=[]
    with tempfile.TemporaryDirectory(prefix='note-pdf-proof-') as temporary:
        tmp=Path(temporary)
        for name in ['static.pdf','annotation-overlap.pdf','user-unit.pdf','scan.pdf','crowded.pdf']:
            expected=manifest['files'][name]
            original=ROOT/'fixtures'/name
            assert sha256((args.proof_directory/name).read_bytes()).hexdigest()==expected['sha256'], 'source asset mutated'
            source=PdfReader(original,strict=True)
            originals=render(args.pdftoppm,original,tmp/(name+'-source'))
            previous=None
            for run in [1,2]:
                path=args.proof_directory/f'{original.stem}-export-{run}.pdf'
                output=PdfReader(path,strict=True)
                assert_structure(name,source,output,expected)
                rendered=render(args.pdftoppm,path,tmp/(name+f'-export-{run}'))
                for i,(src,png,spec) in enumerate(zip(originals,rendered,expected['pages'])):
                    a,b=Image.open(src).convert('RGB'),Image.open(png).convert('RGB')
                    assert a.size==b.size,(name,i,'render size')
                    diff=ImageChops.difference(a,b)
                    width,height=spec['display_points']
                    # All generated ink is centered on the 70..170,180..200 path.
                    # Inflate the allowed rectangle beyond its pressure-aware outline.
                    region=(int(50/width*a.width),int(150/height*a.height),
                            int(195/width*a.width)+2,int(230/height*a.height)+2)
                    assert diff.getbbox() is not None,(name,i,'missing ink')
                    outside=diff.copy()
                    ImageDraw.Draw(outside).rectangle(region,fill=(0,0,0))
                    assert outside.getbbox() is None,(name,i,'changed outside intended ink',outside.getbbox())
                    # A translucent overlay must remain one application on repeated export.
                    if previous is not None:
                        assert ImageChops.difference(b,Image.open(previous[i]).convert('RGB')).getbbox() is None,(name,i,'repeated export differs')
                if name=='static.pdf':
                    plain=render(args.pdftoppm,path,tmp/(name+f'-page-content-{run}'),hide_annotations=True)
                    # This first-page region contains only app ink, away from source annotations.
                    normal=Image.open(rendered[0]).convert('RGB')
                    no_annotations=Image.open(plain[0]).convert('RGB')
                    region=(int(50/595.2756*normal.width),int(150/841.8898*normal.height),
                            int(195/595.2756*normal.width),int(230/841.8898*normal.height))
                    assert ImageChops.difference(normal.crop(region),no_annotations.crop(region)).getbbox() is None, 'handwriting disappears in viewers that omit annotations'
                previous=rendered
                results.append({'file':path.name,'pages':len(output.pages),'structure_text_and_pixels':'pass'})
            layered=args.proof_directory/f'{original.stem}-annotations.pdf'
            assert_structure(name,source,PdfReader(layered,strict=True),expected,annotations=True)
            layered_pixels=render(args.pdftoppm,layered,tmp/(name+'-annotations'))
            for a,b in zip(previous,layered_pixels):
                assert ImageChops.difference(Image.open(a).convert('RGB'),Image.open(b).convert('RGB')).getbbox() is None,(name,'export modes differ visually')
            results.append({'file':layered.name,'pages':len(source.pages),'annotation_layers':'pass'})
        reference=Image.open(args.proof_directory/'intersection-reference.png').convert('RGB')
        for mode in [0,1]:
            path=args.proof_directory/f'intersection-{mode}.pdf'
            assert_intersection_export(path,reference,args.pdftoppm,tmp/f'intersection-{mode}')
            results.append({'file':path.name,'winding_intersections_and_counters':'pass'})
    print(json.dumps({'exports':results,'source_assets_unchanged':True,'repeated_exports_identical':True},indent=2))


if __name__=='__main__':
    main()
