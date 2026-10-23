package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** Page geometry in physical points; changing this value never transforms or deletes ink. */
@Serializable
data class PaperSettings(val widthPoints: Float, val heightPoints: Float, val background: PageBackground) {
    fun requireValid(): PaperSettings = apply {
        require(widthPoints.isFinite() && widthPoints > 0f) { "Page width must be a positive finite size." }
        require(heightPoints.isFinite() && heightPoints > 0f) { "Page height must be a positive finite size." }
        background.requireValid()
    }
}

enum class PaperSettingsTarget { CURRENT_PAGE, FUTURE_PAGES, ALL_PAGES }

fun NotePage.paperSettings() = PaperSettings(widthPoints, heightPoints, background)

/** Conservative pen bounds include pressure expansion; the document and original samples remain intact. */
fun NotePage.resizeWouldHideInk(settings: PaperSettings): Boolean {
    if (settings.widthPoints >= widthPoints && settings.heightPoints >= heightPoints) return false
    return layers.any { layer -> layer.elements.any { element ->
        when (element) {
            is DocumentElement.InkStroke -> element.samples.any { sample ->
                val margin = element.brush.sizePoints
                sample.xPoints - margin < 0f || sample.yPoints - margin < 0f ||
                    sample.xPoints + margin > settings.widthPoints || sample.yPoints + margin > settings.heightPoints
            }
        }
    } }
}
