#!/usr/bin/env python3
"""Inspect only PdfWorkflowTest's invented Markdown outputs with independent pypdf."""
import json
import re
import sys
from pathlib import Path
from pypdf import PdfReader, PageObject
from pypdf.generic import NameObject, DictionaryObject, ArrayObject, IndirectObject, StreamObject

root=Path(sys.argv[1])
report={}
def normalized(value): return re.sub(r'\s+','',value)
for name in ['VIEWING_PRINTING','WITH_ANNOTATIONS','repeat']:
    reader=PdfReader(root/f'{name}.pdf')
    assert len(reader.pages)==6
    seen=set();forms=0
    def inspect(value):
        global forms
        if isinstance(value,IndirectObject):
            key=(value.idnum,value.generation)
            if key in seen:return
            seen.add(key);value=value.get_object()
        if isinstance(value,DictionaryObject):
            assert not any(k in value for k in ['/JS','/JavaScript','/AA','/OpenAction'])
            assert value.get('/Subtype')!='/Image'
            if value.get('/Subtype')=='/Form':forms+=1
            for child in value.values():inspect(child)
        elif isinstance(value,(ArrayObject,list)):
            for child in value:inspect(child)
    inspect(reader.trailer['/Root'])
    pages=[]
    for index,page in enumerate(reader.pages):
        ordinary=page.extract_text();appearance=''
        for reference in page.get('/Annots',[]):
            annotation=reference.get_object()
            assert '/A' not in annotation
            if annotation.get('/Subtype')!='/Stamp':continue
            stream=annotation['/AP']['/N'].get_object()
            probe=PageObject.create_blank_page(width=page.mediabox.width,height=page.mediabox.height)
            probe[NameObject('/Contents')]=stream
            probe[NameObject('/Resources')]=stream['/Resources']
            appearance+=probe.extract_text()
        text=normalized(ordinary+appearance)
        assert text.count(normalized(f'Typed page {index+1}: café αβ'))==1
        assert text.count(normalized('Explicit line two: office fi fl'))==1
        assert 'javascript:alert' not in text  # Link destinations never become visible content/actions.
        pages.append({'page':index+1,'selectable':True,'raster_images':0})
    assert forms>0
    report[name]={'pages':pages,'vector_forms':forms,'active_actions':0}
print(json.dumps(report,indent=2))
