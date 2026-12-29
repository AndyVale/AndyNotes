package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

/** Real native Ink meshes and the same shared pointer filter used by the editor. Disposable pages. */
class LassoDeviceTest {
    @Test fun wholeGroupDragReusesRecordingsAndCancelRestoresInk() = fixture { scenario ->
        var x=0f
        var y=0f
        fun frame(action:(InkEditorView)->Unit):Int {
            val drawn=java.util.concurrent.CountDownLatch(1)
            scenario.onActivity {
                val v=it.inkView
                action(v)
                v.viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
                v.invalidate()
            }
            assertTrue(drawn.await(5,java.util.concurrent.TimeUnit.SECONDS))
            var count=0
            scenario.onActivity { count=it.inkView.chunkRecordingsForTesting }
            return count
        }
        fun checkInk(dx:Int) {
            val image=android.graphics.Bitmap.createBitmap(12,12,android.graphics.Bitmap.Config.ARGB_8888)
            val copied=java.util.concurrent.CountDownLatch(1)
            var status=-1
            scenario.onActivity {
                val loc=IntArray(2)
                it.inkView.getLocationInWindow(loc)
                val cx=loc[0]+x.toInt()+dx
                val cy=loc[1]+y.toInt()
                android.view.PixelCopy.request(it.window,android.graphics.Rect(cx-6,cy-6,cx+6,cy+6),image,{
                    status=it;copied.countDown()
                },it.inkView.handler)
            }
            assertTrue(copied.await(5,java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(android.view.PixelCopy.SUCCESS,status)
            val pixels=IntArray(144)
            image.getPixels(pixels,0,12,0,0,12,12)
            image.recycle()
            assertTrue(pixels.any { android.graphics.Color.blue(it)>android.graphics.Color.red(it)+60 })
        }
        lateinit var original: NotePage
        lateinit var moved: NotePage
        val count=frame { v ->
            x=v.width/2f;y=v.height/2f
            val center=v.documentPointForTesting(x,y)
            val group=List(64) { n ->
                val row=center.second+n-32
                DocumentElement.InkStroke("s$n",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,2f,.1f),
                    listOf(StrokeSample(center.first-24,row,0,.8f),StrokeSample(center.first+24,row,20,.8f)),n.toLong())
            }
            val page = blank().copy(layers=listOf(NoteLayer("layer",group)))
            original = page
            v.setPage(page)
            v.onSelectionEdit = { _, _, replacements, _ ->
                moved = page.copy(layers = listOf(NoteLayer("layer", group.map { requireNotNull(replacements[it.id]) })))
                v.setPage(moved)
                true
            }
            v.tool=InkTool.LASSO
            v.setSelectedStrokeIds(group.mapTo(hashSetOf()) { it.id })
        }
        checkInk(0)
        val start=SystemClock.uptimeMillis()
        assertEquals(count,frame { v ->
            send(v,MotionEvent.ACTION_DOWN,start,listOf(Contact(1,x,y)))
            send(v,MotionEvent.ACTION_MOVE,start,listOf(Contact(1,x+160,y)))
        })
        checkInk(160)
        frame { send(it,MotionEvent.ACTION_CANCEL,start,listOf(Contact(1,x+160,y))) }
        checkInk(0)
        frame { drag(it, x, y, x + 160, y) }
        await(scenario) { !it.selectionPendingForTesting }
        assertEquals(count, frame { it.invalidate() })
        checkInk(160)
        assertEquals(count, frame { it.setPage(original) })
        checkInk(0)
        assertEquals(count, frame { it.setPage(moved) })
        checkInk(160)
    }

    @Test fun largeMoveUsesStagedMeshesWithoutHidingThePage() = fixture { scenario ->
        var rebuild:Boolean?=null
        scenario.onActivity { activity ->
            val v=activity.inkView
            val center=v.documentPointForTesting(v.width/2f,v.height/2f)
            val group=List(64) { stroke("s$it",center.first+it%8,center.second+it/8).copy(captureOrder=it.toLong()) }
            val page=blank().copy(layers=listOf(NoteLayer("layer",group)))
            v.setPage(page)
            val before = v.preparationSnapshot(page)
            v.tool=InkTool.LASSO
            v.setSelectedStrokeIds(group.mapTo(hashSetOf()) { it.id })
            v.onSelectionEdit={ _,_,replacements,_ ->
                val updated=page.copy(layers=listOf(NoteLayer("layer",group.map { replacements.getValue(it.id)!! })))
                rebuild=v.needsPagePreparation(updated)
                v.setPage(updated)
                val after = v.preparationSnapshot(updated)
                for (element in group) {
                    assertSame(before.strokes.getValue(element.id).second, after.strokes.getValue(element.id).second)
                    val shift = after.offsets.getValue(element.id)
                    val sample = after.strokes.getValue(element.id).first.samples.single()
                    assertEquals(element.samples.single().xPoints + shift.x, sample.xPoints, 0.001f)
                    assertEquals(element.samples.single().yPoints + shift.y, sample.yPoints, 0.001f)
                }
                true
            }
            val box=v.selectionBoundsForTesting
            drag(v,box.centerX(),box.centerY(),box.centerX()+80f,box.centerY()+50f)
        }
        await(scenario) { rebuild!=null }
        assertEquals(false,rebuild)
        scenario.onActivity { activity ->
            val v = activity.inkView
            v.setSelectedStrokeIds(emptySet())
            tap(v, v.width/2f + 80f, v.height/2f + 50f)
        }
        await(scenario) { it.selectedStrokeIdsForTesting.isNotEmpty() }
    }
    @Test fun inclusiveTapSelectsTopmostExclusiveTapDoesNothingAndDeleteIsAtomicAcrossLayers() = fixture { scenario ->
        lateinit var original: NotePage
        scenario.onActivity { activity ->
            val v=activity.inkView
            val center=v.documentPointForTesting(v.width/2f,v.height/2f)
            val lower=stroke("lower",center.first,center.second)
            val upper=lower.copy(id="upper",captureOrder=1)
            original=blank().copy(layers=listOf(NoteLayer("lower-layer",listOf(lower)),NoteLayer("upper-layer",listOf(upper))))
            v.setPage(original); v.tool=InkTool.LASSO
            tap(v,v.width/2f,v.height/2f)
        }
        awaitIds(scenario,setOf("upper"))
        scenario.onActivity { activity ->
            val v=activity.inkView
            v.setSelectedStrokeIds(emptySet())
            v.lassoSettings=LassoSettings(inclusion=LassoInclusion.EXCLUSIVE)
            tap(v,v.width/2f,v.height/2f)
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        scenario.onActivity { activity ->
            val v=activity.inkView
            assertTrue(v.selectedStrokeIdsForTesting.isEmpty())
            v.lassoSettings=LassoSettings()
            rectangle(v,v.width/2f-50,v.height/2f-50,v.width/2f+50,v.height/2f+50)
        }
        awaitIds(scenario,setOf("lower","upper"))
        scenario.onActivity { activity ->
            val v=activity.inkView
            var commands=0
            v.onSelectionEdit={ pageId,expected,replacements,_ ->
                commands++
                assertEquals(original.id,pageId)
                assertEquals(setOf("lower","upper"),expected.keys)
                assertTrue(replacements.values.all { it==null })
                v.setPage(original.copy(layers=original.layers.map { it.copy(elements=emptyList()) }))
                true
            }
            val bin=v.selectionDeleteBoundsForTesting
            tap(v,bin.centerX(),bin.centerY())
            assertEquals(1,commands)
            assertTrue(v.selectedStrokeIdsForTesting.isEmpty())
            // Undo publication refreshes the page; surviving identities are never invented.
            v.setPage(original)
            assertTrue(v.selectedStrokeIdsForTesting.isEmpty())
        }
    }

    @Test fun tinySelectionMovesWithPenKeepsMetadataAndOffPageControlsRemainReachable() = fixture { scenario ->
        lateinit var original: NotePage
        lateinit var source: DocumentElement.InkStroke
        var moved: DocumentElement.InkStroke?=null
        scenario.onActivity { activity ->
            val v=activity.inkView
            val center=v.documentPointForTesting(v.width/2f,v.height/2f)
            source=stroke("dot",center.first,center.second)
            original=blank().copy(layers=listOf(NoteLayer("layer",listOf(source))))
            v.setPage(original); v.tool=InkTool.LASSO
            tap(v,v.width/2f,v.height/2f)
        }
        awaitIds(scenario,setOf("dot"))
        scenario.onActivity { activity ->
            val v=activity.inkView
            val density=v.resources.displayMetrics.density
            val box=v.selectionBoundsForTesting
            assertTrue(box.width()>=240*density-1)
            assertTrue(box.height()>=160*density-1)
            v.onSelectionEdit={ _,expected,replacements,_ ->
                assertEquals(source,expected["dot"])
                moved=replacements.getValue("dot")
                v.setPage(original.copy(layers=listOf(NoteLayer("layer",listOf(requireNotNull(moved))))))
                true
            }
            // Movement starts in padded grab space, far from a dot and the Delete button.
            drag(v,box.centerX(),box.centerY(),-v.width.toFloat(),-v.height.toFloat())
        }
        await(scenario) { !it.selectionPendingForTesting && moved!=null }
        scenario.onActivity { activity ->
            val v=activity.inkView
            assertEquals(source.samples.first().pressure,moved!!.samples.first().pressure)
            assertEquals(source.samples.first().tiltRadians,moved!!.samples.first().tiltRadians)
            assertEquals(source.samples.first().orientationRadians,moved!!.samples.first().orientationRadians)
            assertEquals(source.captureOrder,moved!!.captureOrder)
            assertTrue(moved!!.samples.first().xPoints<0)
            assertTrue(moved!!.samples.first().yPoints<0)
            assertEquals(setOf("dot"),v.selectedStrokeIdsForTesting)
            val box=v.selectionBoundsForTesting
            val bin=v.selectionDeleteBoundsForTesting
            assertTrue(box.left>=0 && box.top>=0 && box.right<=v.width && box.bottom<=v.height)
            assertTrue(bin.left>=0 && bin.top>=0 && bin.right<=v.width && bin.bottom<=v.height)
            // Undo preserves the selected source identity, with fresh bounds.
            v.setPage(original)
            assertEquals(setOf("dot"),v.selectedStrokeIdsForTesting)
            assertEquals(v.width/2f,v.selectionBoundsForTesting.centerX(),2f)
        }
    }

    @Test fun secondFingerAndLateCancellationRestoreObjectAndAllowViewportNavigation() = fixture { scenario ->
        scenario.onActivity { activity ->
            val v=activity.inkView
            val center=v.documentPointForTesting(v.width/2f,v.height/2f)
            v.setPage(blank().copy(layers=listOf(NoteLayer("layer",listOf(stroke("dot",center.first,center.second))))))
            v.tool=InkTool.LASSO; tap(v,v.width/2f,v.height/2f)
        }
        awaitIds(scenario,setOf("dot"))
        scenario.onActivity { activity ->
            val v=activity.inkView
            var edits=0; v.onSelectionEdit={ _,_,_,_->edits++;false }
            val box=RectF(v.selectionBoundsForTesting)
            val x=box.centerX();val y=box.centerY();val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(3,x,y,MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(3,x+80,y,MotionEvent.TOOL_TYPE_FINGER)))
            assertTrue(v.selectionBoundsForTesting.centerX()>x)
            send(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),t,
                listOf(Contact(3,x+80,y,MotionEvent.TOOL_TYPE_FINGER),Contact(7,x-80,y,MotionEvent.TOOL_TYPE_FINGER)))
            assertEquals(x,v.selectionBoundsForTesting.centerX(),1f)
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(7,x-180,y,MotionEvent.TOOL_TYPE_FINGER),Contact(3,x+180,y,MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(7,x-260,y,MotionEvent.TOOL_TYPE_FINGER),Contact(3,x+260,y,MotionEvent.TOOL_TYPE_FINGER)))
            // Cross the platform's density-dependent minimum pinch span on phones too.
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(7,x-v.width*0.33f,y,MotionEvent.TOOL_TYPE_FINGER),Contact(3,x+v.width*0.33f,y,MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(7,x-v.width*0.42f,y,MotionEvent.TOOL_TYPE_FINGER),Contact(3,x+v.width*0.42f,y,MotionEvent.TOOL_TYPE_FINGER)))
            assertTrue(v.viewportScaleForTesting>1)
            send(v,MotionEvent.ACTION_CANCEL,t,listOf(Contact(7,x-260,y,MotionEvent.TOOL_TYPE_FINGER),Contact(3,x+260,y,MotionEvent.TOOL_TYPE_FINGER)))
            assertEquals(1f,v.viewportScaleForTesting,0f)
            send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(3,x,y,MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(3,x+90,y,MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_UP,t,listOf(Contact(3,x+90,y,MotionEvent.TOOL_TYPE_FINGER)),MotionEvent.FLAG_CANCELED)
            assertEquals(x,v.selectionBoundsForTesting.centerX(),1f)
            assertEquals(0,edits)
        }
    }

    @Test fun secondEligibleFingerCancelsCornerScaleWithoutDocumentEdit() = fixture { scenario ->
        scenario.onActivity { activity ->
            val v=activity.inkView;val center=v.documentPointForTesting(v.width/2f,v.height/2f)
            v.setPage(blank().copy(layers=listOf(NoteLayer("layer",listOf(stroke("dot",center.first,center.second))))))
            v.tool=InkTool.LASSO;v.setSelectedStrokeIds(setOf("dot"))
            var edits=0;v.onSelectionEdit={ _,_,_,_->edits++;false }
            val box=RectF(v.selectionBoundsForTesting);val h=v.actionBoundsForTesting(SelectionAction.SCALE_TR)
            val x=h.centerX();val y=h.centerY();val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(3,x,y,MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(3,x+100,y-100,MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),t,
                listOf(Contact(3,x+100,y-100,MotionEvent.TOOL_TYPE_FINGER),Contact(7,box.centerX(),box.centerY(),MotionEvent.TOOL_TYPE_FINGER)))
            assertEquals(box,v.selectionBoundsForTesting)
            send(v,MotionEvent.ACTION_CANCEL,t,listOf(Contact(3,x+100,y-100,MotionEvent.TOOL_TYPE_FINGER),Contact(7,box.centerX(),box.centerY(),MotionEvent.TOOL_TYPE_FINGER)))
            assertEquals(0,edits);assertFalse(v.selectionPendingForTesting)
        }
    }

    @Test fun eligibleFingerCommitsAndCanceledPalmDoesNotCancelPenLasso() = fixture { scenario ->
        var edits=0
        lateinit var page:NotePage
        scenario.onActivity { activity ->
            val v=activity.inkView;val center=v.documentPointForTesting(v.width/2f,v.height/2f)
            page=blank().copy(layers=listOf(NoteLayer("layer",listOf(stroke("dot",center.first,center.second)))))
            v.setPage(page);v.tool=InkTool.LASSO;tap(v,v.width/2f,v.height/2f)
        }
        awaitIds(scenario,setOf("dot"))
        scenario.onActivity { activity ->
            val v=activity.inkView;val box=v.selectionBoundsForTesting
            v.onSelectionEdit={ _,_,replacements,_ ->
                edits++
                page=page.copy(layers=listOf(NoteLayer("layer",replacements.values.filterNotNull())))
                v.setPage(page);true
            }
            val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(3,box.centerX(),box.centerY(),MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(3,box.centerX()+60,box.centerY(),MotionEvent.TOOL_TYPE_FINGER)))
            send(v,MotionEvent.ACTION_UP,t,listOf(Contact(3,box.centerX()+60,box.centerY(),MotionEvent.TOOL_TYPE_FINGER)))
        }
        await(scenario) { edits==1 && !it.selectionPendingForTesting }
        scenario.onActivity { activity ->
            val v=activity.inkView;val box=v.selectionBoundsForTesting
            val palm=Contact(7,box.centerX(),box.centerY(),MotionEvent.TOOL_TYPE_FINGER)
            val pen=Contact(1,box.left-30,box.top-30)
            val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,listOf(palm))
            send(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),t,listOf(palm,pen))
            // Simulate reopening settings while the pen is still held. A newly rejected
            // palm contact must not become another menu-dismissal request.
            v.onMenuDismissRequested={ fail("A palm must not dismiss tool settings") }
            val secondPalm=Contact(8,box.right,box.bottom,MotionEvent.TOOL_TYPE_FINGER)
            send(v,MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),t,listOf(palm,pen,secondPalm))
            send(v,MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),t,listOf(palm,pen,secondPalm),MotionEvent.FLAG_CANCELED)
            val end=pen.copy(x=box.right+30,y=box.bottom+30)
            send(v,MotionEvent.ACTION_MOVE,t,listOf(palm,end))
            send(v,MotionEvent.ACTION_POINTER_UP,t,listOf(palm,end),MotionEvent.FLAG_CANCELED)
            send(v,MotionEvent.ACTION_UP,t,listOf(end))
        }
        awaitIds(scenario,setOf("dot"))
        assertEquals(1,edits)
    }

    @Test fun pressureInkOverlapCountsEvenWhenSamplesAreOutsideRegion() = fixture { scenario ->
        scenario.onActivity { activity ->
            val v=activity.inkView;val x=v.width/2f;val y=v.height/2f
            val center=v.documentPointForTesting(x,y)
            val thick=stroke("thick",center.first,center.second).copy(brush=stroke("base",0f,0f).brush.copy(sizePoints=30f))
            v.setPage(blank().copy(layers=listOf(NoteLayer("layer",listOf(thick)))))
            v.tool=InkTool.LASSO
            val bounds=thick.toSdkStroke().shape.computeBoundingBox()!!
            val a=v.documentPointForTesting(0f,0f);val b=v.documentPointForTesting(100f,100f)
            val scale=100f/(b.first-a.first)
            fun sx(value:Float)=(value-a.first)*scale
            fun sy(value:Float)=(value-a.second)*scale
            // Cross the rendered dot's left edge while excluding its original sample center.
            rectangle(v,sx(bounds.xMin-10),sy(center.second-10),sx(center.first-2),sy(center.second+10))
        }
        awaitIds(scenario,setOf("thick"))
    }

    @Test fun onlyAReleasedOutsideFingerTapClearsSelectionWithoutEditing() = fixture { scenario ->
        scenario.onActivity { activity ->
            val v=activity.inkView
            val x=v.width/2f;val y=v.height/2f
            val center=v.documentPointForTesting(x,y)
            val ids=setOf("dot")
            v.setPage(blank().copy(layers=listOf(NoteLayer("layer",listOf(stroke("dot",center.first,center.second))))))
            v.onStrokeCompleted={ error("A finger tap cannot write") }
            v.onSelectionEdit={ _,_,_,_->error("Deselecting cannot edit the document") }
            for(tool in listOf(InkTool.PEN,InkTool.LASSO,InkTool.WRITING)) {
                v.tool=tool
                v.setSelectedStrokeIds(ids)
                val point=Contact(1,x,2f,MotionEvent.TOOL_TYPE_FINGER)
                val pair=listOf(point,point.copy(id=2,x=x+80))
                val t=SystemClock.uptimeMillis()
                fun finger(action:Int,p:Contact=point)=send(v,action,t,listOf(p))
                finger(MotionEvent.ACTION_DOWN)
                finger(MotionEvent.ACTION_MOVE,point.copy(y=y))
                finger(MotionEvent.ACTION_UP)
                assertEquals(ids,v.selectedStrokeIdsForTesting)
                finger(MotionEvent.ACTION_DOWN)
                finger(MotionEvent.ACTION_CANCEL)
                assertEquals(ids,v.selectedStrokeIdsForTesting)
                finger(MotionEvent.ACTION_DOWN)
                send(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),t,pair)
                send(v,MotionEvent.ACTION_POINTER_UP or (1 shl 8),t,pair)
                finger(MotionEvent.ACTION_UP)
                assertEquals(ids,v.selectedStrokeIdsForTesting)
                finger(MotionEvent.ACTION_DOWN)
                assertEquals(ids,v.selectedStrokeIdsForTesting)
                finger(MotionEvent.ACTION_UP)
                assertTrue("Outside finger tap with $tool",v.selectedStrokeIdsForTesting.isEmpty())
            }
        }
    }

    @Test fun rejectedMoveRestoresSelectionAndOutsidePenDragWritesOnFirstContact() = fixture { scenario ->
        var ink=0
        scenario.onActivity { activity ->
            val v=activity.inkView
            val center=v.documentPointForTesting(v.width/2f,v.height/2f)
            v.setPage(blank().copy(layers=listOf(NoteLayer("layer",listOf(stroke("dot",center.first,center.second))))))
            v.tool=InkTool.LASSO; tap(v,v.width/2f,v.height/2f)
        }
        awaitIds(scenario,setOf("dot"))
        scenario.onActivity { activity ->
            val v=activity.inkView
            v.onSelectionEdit={ _,_,_,_->false }
            val box=v.selectionBoundsForTesting
            drag(v,box.centerX(),box.centerY(),box.centerX()+60,box.centerY()+40)
        }
        await(scenario) { !it.selectionPendingForTesting }
        scenario.onActivity { activity ->
            val v=activity.inkView
            assertEquals(v.width/2f,v.selectionBoundsForTesting.centerX(),2f)
            v.tool=InkTool.PEN
            v.onStrokeCompleted={ ink++;true }
            val box=v.selectionBoundsForTesting
            // Stay on the physical page while outside the enlarged interaction box.
            val x=v.width/2f; val y=(box.top-80*v.resources.displayMetrics.density).coerceAtLeast(24f)
            drag(v,x,y,x+80,y)
            assertTrue(v.selectedStrokeIdsForTesting.isEmpty())
        }
        await(scenario) { ink==1 }
    }

    @Test fun batchedFreehandExcursionIsNotATapAndSettingsAreFrozenForEachContact() = fixture { scenario ->
        scenario.onActivity { activity ->
            val v=activity.inkView;val x=v.width/2f;val y=v.height/2f
            val center=v.documentPointForTesting(x,y)
            v.setPage(blank().copy(layers=listOf(NoteLayer("layer",listOf(stroke("dot",center.first,center.second))))))
            v.tool=InkTool.LASSO
            val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(1,x,y)))
            v.lassoSettings=LassoSettings(inclusion=LassoInclusion.EXCLUSIVE)
            send(v,MotionEvent.ACTION_UP,t,listOf(Contact(1,x,y)))
        }
        awaitIds(scenario,setOf("dot"))
        scenario.onActivity { activity ->
            val v=activity.inkView;val x=v.width/2f;val y=v.height/2f
            v.setSelectedStrokeIds(emptySet())
            v.lassoSettings=LassoSettings(LassoShape.FREEHAND,LassoInclusion.EXCLUSIVE)
            val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(1,x-80,y-80)))
            val properties=arrayOf(MotionEvent.PointerProperties().apply { id=1;toolType=MotionEvent.TOOL_TYPE_STYLUS })
            val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x-80;this.y=y-80;pressure=0.6f })
            val batch=MotionEvent.obtain(t,t,MotionEvent.ACTION_MOVE,1,properties,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
            try {
                for((px,py) in listOf(x+80 to y-80,x+80 to y+80,x-80 to y+80,x-80 to y-80)) {
                    coords[0].x=px;coords[0].y=py
                    batch.addBatch(SystemClock.uptimeMillis(),coords,0)
                }
                v.dispatchTouchEvent(batch)
            } finally { batch.recycle() }
            send(v,MotionEvent.ACTION_UP,t,listOf(Contact(1,x-80,y-80)))
        }
        awaitIds(scenario,setOf("dot"))
    }

    @Test fun freehandAndPageChangeCancelStaleSelection() = fixture { scenario ->
        scenario.onActivity { activity ->
            val v=activity.inkView; val x=v.width/2f;val y=v.height/2f
            val center=v.documentPointForTesting(x,y)
            val page=blank().copy(layers=listOf(NoteLayer("layer",listOf(stroke("dot",center.first,center.second)))))
            v.setPage(page); v.tool=InkTool.LASSO
            v.lassoSettings=LassoSettings(LassoShape.FREEHAND,LassoInclusion.EXCLUSIVE)
            val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(1,x-80,y-80)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(1,x+80,y-80)))
            send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(1,x+80,y+80)))
            send(v,MotionEvent.ACTION_UP,t,listOf(Contact(1,x-80,y+80)))
        }
        awaitIds(scenario,setOf("dot"))
        scenario.onActivity { activity ->
            val v=activity.inkView
            rectangle(v,0f,0f,v.width.toFloat(),v.height.toFloat())
            v.setPage(blank().copy(id="other-page"))
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        scenario.onActivity { assertTrue(it.inkView.selectedStrokeIdsForTesting.isEmpty()) }
    }

    @Test fun imageToolSelectsPaddingAndSharesTheLassoDragResizeAndDuplicatePath() = fixture { scenario ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = android.graphics.Bitmap.createBitmap(60, 120, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.RED)
        val buffer = java.io.ByteArrayOutputStream()
        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, buffer))
        val image = DocumentElement.NativeGraphic("photo", 155f, 340f, 280f, 160f,
            NativeGraphicKind.STILL_IMAGE, GraphicAsset.fromBytes(buffer.toByteArray()))
        var page = blank().copy(layers = listOf(NoteLayer("layer", listOf(image))))
        val ready = kotlinx.coroutines.runBlocking { prepareInkPage(page, nativeGraphics = NativeGraphicRenderer(context)) }
        // A wide photo in a tall frame can shed vertical padding without losing its edges.
        val wide = android.graphics.Bitmap.createBitmap(120, 60, android.graphics.Bitmap.Config.ARGB_8888)
        wide.eraseColor(android.graphics.Color.RED)
        val frame = image.copy(xPoints = 0f, yPoints = 0f, widthPoints = 200f, heightPoints = 400f)
        val resized = StrokeTransform(stretchY = .25f).apply(frame)
        val result = android.graphics.Bitmap.createBitmap(200, 400, android.graphics.Bitmap.Config.ARGB_8888)
        PreparedNativeGraphic(resized, wide).draw(android.graphics.Canvas(result))
        assertEquals(android.graphics.Color.RED, result.getPixel(199, 99))
        assertEquals(android.graphics.Color.TRANSPARENT, result.getPixel(100, 100))
        val preview = android.graphics.Bitmap.createBitmap(200, 400, android.graphics.Bitmap.Config.ARGB_8888)
        PreparedNativeGraphic(frame, wide).drawResized(android.graphics.Canvas(preview),
            android.graphics.Matrix().apply { setScale(1f, .25f) })
        assertTrue(preview.sameAs(result))
        val copies = page.copy(layers = listOf(NoteLayer("layer", List(10) { image.copy(id = "copy-$it") })))
        val repeated = kotlinx.coroutines.runBlocking { prepareInkPage(copies, nativeGraphics = NativeGraphicRenderer(context)) }
        assertEquals(ready.estimatedBytes + 9 * 256, repeated.estimatedBytes)
        val display = android.graphics.Bitmap.createBitmap(600, 800, android.graphics.Bitmap.Config.ARGB_8888)
        ready.graphics.getValue("photo").draw(android.graphics.Canvas(display))
        assertEquals(android.graphics.Color.TRANSPARENT, display.getPixel(180, 400))
        assertEquals(android.graphics.Color.RED, display.getPixel(295, 400))
        var changes = 0
        scenario.onActivity {
            val v = it.inkView
            v.publishPreparedPage(page, ready, emptySet())
            v.tool = InkTool.IMAGE
            v.onElementSelectionEdit = { _, _, replacements, insertions ->
                val elements = page.layers.single().elements.map { replacements[it.id] ?: it }
                page = page.copy(layers = listOf(NoteLayer("layer", elements + insertions.values.flatten())))
                v.setPage(page)
                changes++
                true
            }
            val scale = 100f / (v.documentPointForTesting(100f, 0f).first - v.documentPointForTesting(0f, 0f).first)
            val center = v.documentPointForTesting(v.width / 2f, v.height / 2f)
            tap(v, v.width / 2f + (180f - center.first) * scale, v.height / 2f + (400f - center.second) * scale)
            assertEquals(setOf("photo"), v.selectedStrokeIdsForTesting)
            val frame = RectF(v.selectionBoundsForTesting)
            val t = SystemClock.uptimeMillis()
            fun finger(action: Int, dx: Float) = send(v, action, t, listOf(Contact(2, frame.centerX() + dx,
                frame.centerY(), MotionEvent.TOOL_TYPE_FINGER)))
            finger(MotionEvent.ACTION_DOWN, 0f)
            finger(MotionEvent.ACTION_MOVE, 80f)
            finger(MotionEvent.ACTION_UP, 80f)
        }
        await(scenario) { changes == 1 }
        scenario.onActivity {
            val moved = page.layers.single().elements.single() as DocumentElement.NativeGraphic
            assertTrue(moved.xPoints > image.xPoints)
            val v = it.inkView
            val h = v.actionBoundsForTesting(SelectionAction.SCALE_BR)
            drag(v, h.centerX(), h.centerY(), h.centerX() + 70f, h.centerY() + 40f)
        }
        await(scenario) { changes == 2 }
        scenario.onActivity {
            assertTrue((page.layers.single().elements.single() as DocumentElement.NativeGraphic).widthPoints > image.widthPoints)
            val v = it.inkView
            val button = v.actionBoundsForTesting(SelectionAction.DUPLICATE)
            tap(v, button.centerX(), button.centerY())
        }
        await(scenario) { changes == 3 }
        scenario.onActivity {
            val copy = page.layers.single().elements.last() as DocumentElement.NativeGraphic
            assertSame(image.asset, copy.asset)
            assertNotEquals(image.id, copy.id)
            assertEquals(setOf(copy.id), it.inkView.selectedStrokeIdsForTesting)
        }
        fun copy() = page.layers.single().elements.last() as DocumentElement.NativeGraphic
        val before = copy()
        scenario.onActivity {
            val v = it.inkView
            val h = v.actionBoundsForTesting(SelectionAction.RESIZE_R)
            assertFalse(h.isEmpty)
            drag(v, h.centerX(), h.centerY(), h.centerX() - 90f, h.centerY())
        }
        await(scenario) { changes == 4 }
        val narrower = copy()
        assertTrue(narrower.widthPoints < before.widthPoints)
        assertEquals(before.heightPoints, narrower.heightPoints, .001f)
        assertEquals(before.xPoints, narrower.xPoints, .001f)
        scenario.onActivity {
            val v = it.inkView
            val h = v.actionBoundsForTesting(SelectionAction.RESIZE_T)
            drag(v, h.centerX(), h.centerY(), h.centerX(), h.centerY() + 70f)
        }
        await(scenario) { changes == 5 }
        assertTrue(copy().heightPoints < narrower.heightPoints)
        assertEquals(narrower.widthPoints, copy().widthPoints, .001f)
        assertEquals(narrower.yPoints + narrower.heightPoints, copy().yPoints + copy().heightPoints, .001f)
        assertSame(before.asset, copy().asset)
    }

    private fun fixture(test:(ActivityScenario<InkTestActivity>)->Unit) {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            await(scenario) { it.width>0 && it.height>0 }
            scenario.onActivity { it.inkView.setPage(blank()) }
            test(scenario)
        }
    }
    private fun awaitIds(scenario:ActivityScenario<InkTestActivity>,ids:Set<String>)=await(scenario) { it.selectedStrokeIdsForTesting==ids }
    private fun await(scenario:ActivityScenario<InkTestActivity>,condition:(InkEditorView)->Boolean) {
        val deadline=SystemClock.uptimeMillis()+10000
        while(SystemClock.uptimeMillis()<deadline) {
            var done=false
            scenario.onActivity { done=condition(it.inkView) }
            if(done) return
            SystemClock.sleep(10)
        }
        fail("Selection did not reach the expected state")
    }
    private fun blank()=DocumentFactory.blankA4("document","page","layer",0).pages.single()
    private fun stroke(id:String,x:Float,y:Float)=DocumentElement.InkStroke(id,
        InkBrush(InkBrushFamily.PRESSURE_PEN,0xFF000000,2f,0.1f),
        listOf(StrokeSample(x,y,0,pressure=0.6f,tiltRadians=0.2f,orientationRadians=0.4f)),0)
    private fun tap(v:InkEditorView,x:Float,y:Float) { val t=SystemClock.uptimeMillis();send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(1,x,y)));send(v,MotionEvent.ACTION_UP,t,listOf(Contact(1,x,y))) }
    private fun rectangle(v:InkEditorView,x:Float,y:Float,ex:Float,ey:Float)=drag(v,x,y,ex,ey)
    private fun drag(v:InkEditorView,x:Float,y:Float,ex:Float,ey:Float) {
        val t=SystemClock.uptimeMillis();send(v,MotionEvent.ACTION_DOWN,t,listOf(Contact(1,x,y)))
        send(v,MotionEvent.ACTION_MOVE,t,listOf(Contact(1,ex,ey)));send(v,MotionEvent.ACTION_UP,t,listOf(Contact(1,ex,ey)))
    }
    private data class Contact(val id:Int,val x:Float,val y:Float,val tool:Int=MotionEvent.TOOL_TYPE_STYLUS)
    private fun send(v:InkEditorView,action:Int,time:Long,contacts:List<Contact>,flags:Int=0) {
        val props=contacts.map { c->MotionEvent.PointerProperties().apply { id=c.id;toolType=c.tool } }.toTypedArray()
        val coords=contacts.map { c->MotionEvent.PointerCoords().apply { x=c.x;y=c.y;pressure=0.6f } }.toTypedArray()
        val event=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,contacts.size,props,coords,0,0,1f,1f,0,0,
            if(contacts.first().tool==MotionEvent.TOOL_TYPE_FINGER) InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_STYLUS,flags)
        try { v.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
