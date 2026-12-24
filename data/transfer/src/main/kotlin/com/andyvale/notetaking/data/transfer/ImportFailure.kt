package com.andyvale.notetaking.data.transfer

import com.andyvale.notetaking.core.contracts.PdfImportOutcome
import com.andyvale.notetaking.format.xopp.XoppRejected
import kotlinx.coroutines.CancellationException

/** Only fixed descriptions may cross the provider/parser boundary into UI feedback. */
internal enum class ImportProblem(val feedback: String) {
    PROVIDER_TIMEOUT("The document provider timed out. Check the connection or try a local copy."),
    PICKER("Choose documents using the file picker."),
    INPUT_SIZE("An input exceeds the 64 MiB import limit."),
    SELECTION("Select one XOPP document, its PDF dependency and optional companion metadata, or one PDF document."),
    ZIP("ZIP projects are not ordinary XOPP documents."),
    ORIGINAL("Select one ordinary gzip/XML XOPP document. ZIP projects are not supported."),
    FORMULAS("The XOPP exceeds the supported formula composition limit."),
    ATTACHMENT_NAME("The provider must expose the project filename to resolve its attachment."),
    EXTRA_INPUT("Select only the required PDF and optional companion metadata with the XOPP document."),
    MISSING_PDF("The required PDF was not selected. Select the XOPP document and its matching PDF dependency together."),
    UNRELATED_INPUT("The additional selected document is not a dependency of this project."),
    MEMORY("An imported page exceeds the supported preparation memory limit."),
    DIMENSIONS("A page exceeds the supported physical dimensions."),
    DOTS("The dotted paper exceeds the supported pattern limit."),
    PDF_PAGE("The XOPP background references a missing PDF page."),
    PDF_SIZE("Resized PDF backgrounds are not supported without an explicit conversion."),
    LAYER_NAME("An imported layer name exceeds the supported size."),
    PIXELS("The imported images exceed the aggregate pixel limit."),
    CACHE_SIZE("The formula caches exceed the aggregate decoding limit."),
    CACHE_COUNT("The project exceeds the supported distinct formula cache limit."),
    PDF_CONTENT("A PDF dependency or formula cache is invalid, unsafe or unsupported."),
    PUBLICATION("The imported note could not be saved. Check storage and the selected folder, then retry."),
    INVALID("The XOPP contains unsupported or invalid content."),
    DEPENDENCY("The XOPP dependency could not be validated."),
    UNKNOWN("Import failed. Check the selected files and available storage, then retry."),
}

internal class ImportRejected(val problem: ImportProblem) : Exception(problem.name)

internal fun requireInput(valid: Boolean, problem: ImportProblem) {
    if (!valid) throw ImportRejected(problem)
}

internal fun importFailure(failure: Exception): PdfImportOutcome.Failed {
    val feedback = when (failure) {
        is CancellationException -> throw failure
        is ImportRejected -> failure.problem.feedback
        is XoppRejected -> failure.reason.description
        is IllegalArgumentException -> ImportProblem.INVALID.feedback
        is IllegalStateException -> ImportProblem.DEPENDENCY.feedback
        else -> ImportProblem.UNKNOWN.feedback
    }
    return PdfImportOutcome.Failed(feedback)
}
