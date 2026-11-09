#!/usr/bin/env python3
"""Compare the eight synthetic standalone SVGs using CairoSVG, independent of Android paths."""
import io
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
import cairosvg
from PIL import Image, ImageFilter

root=Path(sys.argv[1]);report=[]
for index in range(8):
    svg=ET.fromstring((root/f'formula-{index}.svg').read_bytes())
    box=[float(v) for v in svg.attrib['viewBox'].split()]
    width=box[2]*.032;height=box[3]*.032
    svg.set('width',str(width));svg.set('height',str(height))
    native=Image.open(root/f'native-{index}.png').convert('RGB')
    outer=ET.Element('svg',{'xmlns':'http://www.w3.org/2000/svg','width':str(native.width),'height':str(native.height)})
    ET.SubElement(outer,'rect',{'width':'100%','height':'100%','fill':'white'})
    group=ET.SubElement(outer,'g',{'transform':'translate(20,20)'});group.append(svg)
    png=cairosvg.svg2png(bytestring=ET.tostring(outer),unsafe=False)
    independent=Image.open(io.BytesIO(png)).convert('RGB')
    def mask(image):return image.convert('L').point(lambda value:255 if value<192 else 0)
    a=mask(native);b=mask(independent)
    expanded_a=a.filter(ImageFilter.MaxFilter(3));expanded_b=b.filter(ImageFilter.MaxFilter(3))
    def pixels(image):
        return image.get_flattened_data() if hasattr(image,'get_flattened_data') else image.getdata()
    missing=sum(x>0 and y==0 for x,y in zip(pixels(a),pixels(expanded_b)))
    extra=sum(x>0 and y==0 for x,y in zip(pixels(b),pixels(expanded_a)))
    assert missing==0 and extra==0,(index,missing,extra)
    report.append({'formula':index,'unmatched_native':missing,'unmatched_independent':extra})
print(json.dumps(report,indent=2))
