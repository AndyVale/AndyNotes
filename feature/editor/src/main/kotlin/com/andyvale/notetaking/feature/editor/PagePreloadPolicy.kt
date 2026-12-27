package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import kotlin.math.min

internal data class PagePreparationCost(val bytes: Long, val workMillis: Double, val fixedBytes:Long=0)
internal data class PreloadResources(
    val budgetBytes: Long,
    val workBudgetMillis: Double = 2_000.0,
    val speculationAllowed: Boolean = true,
    val admissionReserveBytes:Long = 0,
)

/** A contiguous, resource-sized interval around the requested page, nearest pages first. */
internal object PagePreloadPolicy {
    fun window(costs: List<PagePreparationCost>, current: Int, ready: Set<Int>, direction: Int,
        resources: PreloadResources, spentMillis: Double): List<Int> {
        if (current !in costs.indices) return emptyList()
        val result = arrayListOf(current)
        var used = costs[current].bytes
        if (used >= resources.budgetBytes) return result
        var work = 0.0
        var left = current - 1
        var right = current + 1
        var leftBlocked = false
        var rightBlocked = false
        while ((!leftBlocked && left >= 0) || (!rightBlocked && right < costs.size)) {
            val useRight = when {
                leftBlocked || left < 0 -> true
                rightBlocked || right >= costs.size -> false
                right - current != current - left -> right - current < current - left
                else -> direction >= 0
            }
            val index = if (useRight) right else left
            val cost = costs[index]
            val extraWork = if (index in ready) 0.0 else cost.workMillis
            val reserve=if(index in ready)0L else resources.admissionReserveBytes
            if ((!resources.speculationAllowed && index !in ready) || cost.bytes > (resources.budgetBytes - used - reserve).coerceAtLeast(0) ||
                extraWork > (resources.workBudgetMillis - spentMillis - work).coerceAtLeast(0.0)) {
                if (useRight) rightBlocked = true else leftBlocked = true
            } else {
                result += index
                used += cost.bytes
                work += extraWork
                if (useRight) right++ else left--
            }
        }
        return result
    }

    /** Visible resources win. Share the remaining bytes between visits and nearby work.
     * A retained page is never fetched just because it has a high visit count. */
    fun retain(
        costs: List<PagePreparationCost>, pinned: Set<Int>, nearby: List<Int>,
        ranked: List<Int>, ready: Set<Int>, resources: PreloadResources,
    ): List<Int> {
        val retained = LinkedHashSet(pinned)
        var free = (resources.budgetBytes - pinned.sumOf { costs[it].bytes }).coerceAtLeast(0)
        val visitBudget = free / 2
        // Allow one full page when half the available space would only fit a fraction.
        for (index in ranked) {
            val bytes = costs[index].bytes
            if (bytes <= free && (retained.size == pinned.size || free - bytes >= visitBudget)) {
                retained += index
                free -= bytes
            }
        }
        for (index in nearby) {
            if (index in retained) continue
            val reserve = if (index in ready) 0L else resources.admissionReserveBytes
            if (costs[index].bytes <= free - reserve) {
                retained += index
                free -= costs[index].bytes
            }
        }
        // Lend unused space back to previously visited pages, e.g. under power saving.
        for (index in ranked) {
            if (costs[index].bytes <= free && retained.add(index)) free -= costs[index].bytes
        }
        return retained.toList()
    }

    /** First-use hint; prepared public geometry refines bytes and measured work refines scheduling. */
    fun estimate(page: NotePage): PagePreparationCost {
        var samples = 0L
        var strokes = 0L
        var importedBytes=0L
        var importedWork=0.0
        (page.background as? PageBackground.XoppPaper)?.let { paper ->
            val units=when(paper.style) {
                com.andyvale.notetaking.core.document.XoppPaperStyle.DOTTED -> page.widthPoints.toDouble()*page.heightPoints/(14.17*14.17)
                com.andyvale.notetaking.core.document.XoppPaperStyle.GRAPH -> (page.widthPoints+page.heightPoints)/14.17
                com.andyvale.notetaking.core.document.XoppPaperStyle.LINED,com.andyvale.notetaking.core.document.XoppPaperStyle.RULED -> page.heightPoints/24.0
                else -> 0.0
            }
            importedBytes+=2048L+(units*256).toLong();importedWork+=units*.001
        }
        page.layers.forEach { layer -> layer.elements.forEach { element ->
            if (element is DocumentElement.InkStroke) { strokes++; samples += element.samples.size }
            if(element is DocumentElement.NativeStroke) { importedBytes+=2048L+element.points.size*512L;importedWork+=element.points.size*.02 }
            if(element is DocumentElement.NativeGraphic) { importedBytes+=16L*1024*1024;importedWork+=100.0 }
        } }
        val pdf = page.background as? PageBackground.Pdf
        val bitmap = pdf?.geometry?.let { geometry ->
            val scale = 2048.0 / maxOf(geometry.widthPoints, geometry.heightPoints)
            (geometry.widthPoints * scale).toLong() * (geometry.heightPoints * scale).toLong() * 4
        } ?: 0L
        val fixed=8192L+bitmap+if(pdf!=null)262144L else 0L
        return PagePreparationCost(fixed + importedBytes + samples * 256 + strokes * 2048,
            importedWork + maxOf(0.1, samples * .008 + strokes * .02) + if (pdf != null) 100.0 else 0.0,fixed+importedBytes)
    }

    fun memoryBudget(memoryClassMiB: Int, lowRam: Boolean, availableHeadroom: Long): Long {
        val mib = 1024L * 1024
        val normal = if (lowRam) (memoryClassMiB / 8).coerceIn(8, 24) else (memoryClassMiB / 4).coerceIn(24, 96)
        return min(normal * mib, (availableHeadroom / 8).coerceAtLeast(0))
    }
}
