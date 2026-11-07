local out=assert(os.getenv("PEN_STYLE_PROOF"))
function initUi()
 app.registerUi{menu="Author pen style proof",callback="author",accelerator="<Control><Alt>F8"}
 app.registerUi{menu="Edit pen style proof",callback="edit",accelerator="<Control><Alt>F9"}
 app.registerUi{menu="Edit individual mark",callback="editMark",accelerator="<Control><Alt>F10"}
end
function author()
 app.setPageSize(400,300);app.changeCurrentPageBackground("plain");app.setCurrentLayerName("Pen style proof")
 local strokes={}
 for i,style in ipairs({"dash","dot"}) do
  table.insert(strokes,{x={30,90,150,210,270,330},y={40*i,40*i,40*i,40*i,40*i,40*i},pressure={0.5,1,2,1,0.5,0.5},tool="pen",width=1,color=0x193c90,lineStyle=style})
 end
 -- Explicit marks preserve phase=2 after trimming a native 6-on/3-off line.
 for start=28,328,9 do
  local a=math.max(30,start);local b=math.min(330,start+6)
  if b>a then table.insert(strokes,{x={a,b},y={130,130},tool="pen",width=1,color=0xcc3333,lineStyle="plain"}) end
 end
 app.addStrokes{strokes=strokes,allowUndoRedoAction="grouped"}
 app.activateAction("save")
 local f=assert(io.open(out.."/authored.marker","w"));f:write("Native API author invoked");f:close()
end
function edit()
 app.setCurrentLayer(1,true)
 local strokes=app.getStrokes("layer")
 app.addToSelection({strokes[1].ref});app.changeToolColor{color=0x228844,selection=true};app.clearSelection()
 app.activateAction("save")
 local f=assert(io.open(out.."/edited.marker","w"));f:write("Native edit invoked");f:close()
end

function editMark()
 app.setCurrentLayer(1,true)
 local strokes=app.getStrokes("layer")
 app.addToSelection({strokes[3].ref});app.changeToolColor{color=0x228844,selection=true};app.clearSelection()
 app.activateAction("save")
 local f=assert(io.open(out.."/mark-edited.marker","w"));f:write("Native individual mark edit invoked");f:close()
end
