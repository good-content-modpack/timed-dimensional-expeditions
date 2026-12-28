package com.goodcontent.timedexpeditions.data

/** Old generated configs survive removal of bundled defaults; never reactivate retired destinations. */
internal object RetiredFontDefinitions {
    private val retiredIds = setOf("ratlantis", "rats:ratlantis")

    fun isRetired(id: String?, targetDimension: String?, instanceTemplateId: String?): Boolean =
        id?.trim() == "ratlantis" ||
            targetDimension?.trim() in retiredIds || instanceTemplateId?.trim() in retiredIds ||
            (targetDimension.isNullOrBlank() && instanceTemplateId.isNullOrBlank() && id?.trim() in retiredIds)
}
