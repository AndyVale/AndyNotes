#!/usr/bin/env python3
"""Read-only checks on this trusted synthetic corpus, not an untrusted format parser."""
import gzip
from pathlib import Path
import xml.etree.ElementTree as ET
from PIL import Image, ImageChops, ImageFilter
from pypdf import PdfReader
from pypdf.generic import ContentStream

ROOT=Path(__file__).parent/'evidence'

def vector_only(name):
    reader=PdfReader(ROOT/name)
    assert len(reader.pages)==1
    paints=[];images=[];seen=set()
    def scan(stream,resources):
        if stream is not None:
            paints.extend(op for _,op in ContentStream(stream,reader).operations if op in (b'f',b'f*',b'S',b's'))
        for key,ref in resources.get('/XObject',{}).items():
            obj=ref.get_object()
            if obj.get('/Subtype')=='/Image':images.append(str(key))
            elif obj.get('/Subtype')=='/Form' and id(obj) not in seen:
                seen.add(id(obj));scan(obj,obj.get('/Resources',{}))
    for page in reader.pages:
        scan(page.get_contents(),page.get('/Resources',{}))
        for ref in page.get('/Annots',[]):
            normal=ref.get_object().get('/AP',{}).get('/N')
            if normal:scan(normal.get_object(),normal.get_object().get('/Resources',{}))
    assert paints and not images,(name,len(paints),images)
    print(name,'vector paint operations:',len(paints))

if __name__=='__main__':
    for name in ['magic-VIEWING_PRINTING.pdf','magic-WITH_ANNOTATIONS.pdf','magic-native.pdf']:vector_only(name)
    a=Image.open(ROOT/'magic-viewing.png').convert('RGB')
    b=Image.open(ROOT/'magic-annotations.png').convert('RGB')
    assert ImageChops.difference(a,b).getbbox() is None
    native=Image.open(ROOT/'magic-native.png').convert('RGB');assert native.size==a.size
    # Compare painted footprints across independent renderers, allowing edge antialiasing.
    def mask(image):return [min(pixel)<180 for pixel in image.get_flattened_data()]
    first=mask(a);second=mask(native)
    intersection=sum(x and y for x,y in zip(first,second));union=sum(x or y for x,y in zip(first,second))
    overlap=intersection/union
    def expanded(image):return mask(image.filter(ImageFilter.MinFilter(3)))
    expanded_first=expanded(a);expanded_second=expanded(native)
    forward=sum(x and y for x,y in zip(first,expanded_second))/sum(first)
    backward=sum(x and y for x,y in zip(second,expanded_first))/sum(second)
    # A one-pixel tolerance accounts for different native outline/cap antialiasing
    # at this 1200-pixel A4 render. Keep the raw overlap visible; do not claim equality.
    assert min(forward,backward)>.99,(forward,backward)
    print('Raw native/Android footprint overlap:',round(overlap,4),
          'coverage within one pixel:',round(forward,4),round(backward,4))
    root=ET.fromstring(gzip.decompress((ROOT/'magic-projections.xopp').read_bytes()))
    strokes=root.findall('.//stroke');assert len(strokes)>6
    assert [s.get('style','plain') for s in strokes[:6]]==['plain','dash','dot','plain','dash','dot']
    assert all(s.get('tool')=='pen' and len(s.get('width').split())==1 for s in strokes)
    assert all(s.get('style','plain')=='plain' for s in strokes[6:])
    # The fork is split into a three-point shaft/wing and separate editable marks.
    assert len(strokes[5].text.split())==6
    print('Editable native strokes:',len(strokes),'including phase-preserving arrow marks')
