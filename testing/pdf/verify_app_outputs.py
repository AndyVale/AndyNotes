#!/usr/bin/env python3
"""Inspect actual PdfWorkflowTest outputs with independent pypdf and Poppler."""
import argparse
import json
from pathlib import Path
import tempfile
from PIL import Image, ImageChops, ImageDraw
from pypdf import PdfReader
from verify_backend_outputs import render


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('directory',type=Path)
    parser.add_argument('--pdftoppm',default='pdftoppm')
    args=parser.parse_args()
    source_path=Path(__file__).resolve().parent/'fixtures/static.pdf'
    source=PdfReader(source_path,strict=True)
    first=args.directory/'annotated-mixed.pdf'
    output=PdfReader(first,strict=True)
    assert len(output.pages)==6
    for old,new in enumerate([0,2,3,4,5]):
        a,b=source.pages[old],output.pages[new]
        assert a.mediabox==b.mediabox and a.cropbox==b.cropbox
        assert a.rotation==b.rotation and a.user_unit==b.user_unit
        assert a.extract_text()==b.extract_text()
        assert a.get_contents().get_data() in b.get_contents().get_data()
        assert len(a.images)==len(b.images)
    paper=output.pages[1]
    assert tuple(map(float,paper.mediabox))==(0,0,420,595)
    assert len(paper.images)==0 and b' S' in paper.get_contents().get_data()
    assert not output.pages[0].get('/Annots'), 'viewing export still depends on annotation rendering'
    layered=PdfReader(args.directory/'with-annotations.pdf',strict=True)
    assert len(layered.pages)==len(output.pages)
    assert layered.pages[0]['/Annots'][-1].get_object()['/Subtype']=='/Stamp'
    assert layered.pages[1]['/Annots'][-1].get_object()['/Subtype']=='/Stamp', 'paper handwriting must remain separate too'
    only=PdfReader(args.directory/'paper-only.pdf',strict=True)
    assert len(only.pages)==1 and not only.pages[0].images
    assert abs(float(only.pages[0].mediabox.width)-595.2756)<0.001
    with tempfile.TemporaryDirectory(prefix='pdf-app-review-') as temporary:
        tmp=Path(temporary)
        before=render(args.pdftoppm,source_path,tmp/'original')
        after=render(args.pdftoppm,first,tmp/'edited')
        again=render(args.pdftoppm,args.directory/'annotated-mixed-repeat.pdf',tmp/'repeat')
        layered_pixels=render(args.pdftoppm,args.directory/'with-annotations.pdf',tmp/'layered')
        for a,b in zip(after,layered_pixels):
            assert ImageChops.difference(Image.open(a),Image.open(b)).getbbox() is None, 'PDF/paper export modes differ visually'
        no_annotations=render(args.pdftoppm,first,tmp/'without-annotations',hide_annotations=True)
        for a,b in zip(after,no_annotations):
            assert ImageChops.difference(Image.open(a),Image.open(b)).getbbox() is None, 'viewing export lost annotation content'

        for old,new in enumerate([0,2,3,4,5]):
            a,b=Image.open(before[old]).convert('RGB'),Image.open(after[new]).convert('RGB')
            difference=ImageChops.difference(a,b)
            if old==0:
                assert difference.getbbox() is not None, 'annotation missing'
                ImageDraw.Draw(difference).rectangle((int(60/595.2756*a.width),int(155/841.8898*a.height),
                    int(210/595.2756*a.width),int(230/841.8898*a.height)),fill=(0,0,0))
            assert difference.getbbox() is None, ('unintended change',old,difference.getbbox())
        for a,b in zip(after,again):
            assert ImageChops.difference(Image.open(a),Image.open(b)).getbbox() is None, 'double-applied ink'
    print(json.dumps({'pages':6,'text_geometry_original_vectors':'pass','paper_vectors':'pass',
        'unaffected_regions':'identical','repeated_exports':'identical'},indent=2))

if __name__=='__main__':
    main()
