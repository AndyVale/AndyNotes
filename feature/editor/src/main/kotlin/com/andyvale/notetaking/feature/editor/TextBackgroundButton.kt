package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.background
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected

/** The conventional checkerboard represents an empty/transparent background. */
@Composable
internal fun TransparentBackgroundButton(selected:Boolean,onClick:()->Unit) {
    IconButton(onClick=onClick,modifier=Modifier.testTag("text_background_transparent")
        .semantics { this.selected=selected }
        .then(if(selected)Modifier.background(MaterialTheme.colorScheme.secondaryContainer,MaterialTheme.shapes.small) else Modifier)) {
        Icon(painterResource(R.drawable.ic_transparent_checkerboard),stringResource(R.string.editor_transparent),tint=Color.Unspecified)
    }
}
