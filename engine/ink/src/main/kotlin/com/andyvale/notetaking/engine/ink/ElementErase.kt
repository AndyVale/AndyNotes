package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.DocumentElement

/** Worker-completed erasing remains tied to the original page and immutable sources. */
data class ElementErase(val pageId:String,val expected:Map<String,DocumentElement>,val replacements:Map<String,List<DocumentElement>>)
