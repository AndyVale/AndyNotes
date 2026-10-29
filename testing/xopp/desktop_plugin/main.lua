-- Runs only in an isolated desktop proof profile. Never load private notes here.
local output=assert(os.getenv("XOPP_PROOF_DIR"),"XOPP_PROOF_DIR must name the synthetic output directory")
local function record(name,value)
    local file=assert(io.open(output.."/"..name,"w"));file:write(value);file:close()
end
local function text(body,x,y,size,font)
    return {text=body,x=x,y=y,font={name=font or "DejaVu Sans",size=size or 12},color=0x172554}
end
local function export(name)
    app.activateAction("save")
    app.export{outputFile=output.."/"..name..".pdf",background="all"}
    record(name..".marker","Executed by Xournal++ 1.3.8 desktop Lua API; inspect saved file and export completion separately.\n")
end
function initUi()
    app.registerUi{menu="Proof: author native fixtures",callback="authorProof",accelerator="<Control><Alt>F8"}
    app.registerUi{menu="Proof: edit native objects",callback="editProof",accelerator="<Control><Alt>F9"}
    app.registerUi{menu="Proof: untouched save",callback="resaveProof",accelerator="<Control><Alt>F10"}
    app.registerUi{menu="Proof: save current probe",callback="saveProbe",accelerator="<Control><Alt>F11"}
end
function authorProof()
    app.setCurrentPage(1);app.setPageSize(595.2756,841.8898)
    app.changeCurrentPageBackground("plain");app.setCurrentLayerName("Lower ink")
    app.addTexts{texts={text("Native desktop proof: ink and overlap",36.25,30.125,16.75)}}
    app.addStrokes{strokes={
        {x={45.25,180.5,300.75},y={100.125,100.125,140.5},tool="pen",width=2.75,color=0x193c90},
        {x={45,130,215,300},y={180,160,200,180},pressure={1.25,3.5,7.75,2},tool="pen",width=2.75,color=0xcc3333},
        {x={50,300,50,300},y={260,260,290,290},tool="highlighter",width=24,color=0xffff00},
        {x={170,170},y={230,320},tool="highlighter",width=24,color=0x00aaff}
    },allowUndoRedoAction="grouped"}
    app.activateAction("layer-new-above-current");app.setCurrentLayerName("Upper objects")
    app.addTexts{texts={text("Top layer\nExplicit newline; café α Ω",36.25,350.125,12.75)}}
    app.addImages{images={{path=output.."/alpha-image.png",x=36.5,y=430.25,maxWidth=160,maxHeight=90}}}
    app.activateAction("new-page-at-end");app.setPageSize(420.25,595.5)
    app.changeCurrentPageBackground("graph");app.setCurrentLayerName("Fractional fonts")
    local texts={}
    local names={"DejaVu Sans","DejaVu Serif","DejaVu Sans Mono"}
    local variants={""," Italic"," Bold"," Bold Italic"}
    local y=30.125
    for _,family in ipairs(names) do
        for _,variant in ipairs(variants) do
            table.insert(texts,text(family..variant.."\nFractional 12.75; fi fl café α Ω",24.25,y,12.75,family..variant))
            y=y+44
        end
    end
    app.addTexts{texts=texts,allowUndoRedoAction="grouped"}
    local backgrounds={"lined","ruled","dotted","plain"}
    for i,background in ipairs(backgrounds) do
        app.activateAction("new-page-at-end");app.setPageSize(595.25+i*.125,420.5+i*.25)
        app.changeCurrentPageBackground(background);app.setCurrentLayerName("Paper "..background)
        app.addTexts{texts={text("Native paper: "..background,36.25,40.125,14.25)}}
    end
    app.setCurrentPage(1)
    local families=app.getFonts().families;table.sort(families)
    record("desktop-font-families.txt",table.concat(families,"\n").."\n")
    export("native-authored")
end
function editProof()
    app.setCurrentPage(1);app.setCurrentLayer(1,true)
    local strokes=app.getStrokes("layer")
    app.addToSelection({strokes[1].ref});app.changeToolColor{color=0x00aa44,selection=true}
    app.clearSelection()
    app.setCurrentLayer(2,true)
    local texts=app.getTexts("layer")
    app.addToSelection({texts[1].ref});app.changeToolColor{color=0x883399,selection=true}
    app.clearSelection()
    app.addTexts{texts={text("Desktop edit marker",36.25,560.125,10.5)}}
    export("native-edited")
end
function resaveProof()
    app.setCurrentPage(1);app.setCurrentLayer(1,true)
    app.setCurrentLayerName("temporary proof dirty flag");app.setCurrentLayerName("Lower ink")
    export("untouched-resave")
end
function saveProbe()
    app.setCurrentPage(1);app.setCurrentLayer(1,true)
    local original=os.getenv("XOPP_PROOF_LAYER_NAME") or "Lower ink"
    app.setCurrentLayerName("temporary proof dirty flag");app.setCurrentLayerName(original)
    app.activateAction("save")
    record("probe-save.marker","Native writer save requested; inspect output completion separately.\n")
end
