package dev.pocketcut.core

/** Stable serialized IDs, schema and controls live here; Android rendering lives in EffectCompiler. */
data class EffectParameter(val key: String, val label: String, val min: Float, val max: Float, val default: Float)
data class EffectDefinition(
    val id: String,
    val label: String,
    val parameters: List<EffectParameter> = emptyList(),
    val acceptsText: Boolean = false,
) {
    fun defaultSpec() = EffectSpec(id, parameters.associate { it.key to it.default })
}

object EffectCatalog {
    val definitions = listOf(
        EffectDefinition("brightness", "Brightness", listOf(EffectParameter("amount", "Brightness", -1f, 1f, 0f))),
        EffectDefinition("contrast", "Contrast", listOf(EffectParameter("amount", "Contrast", -1f, 1f, 0f))),
        EffectDefinition("saturation", "Saturation", listOf(EffectParameter("amount", "Saturation", -100f, 100f, 0f))),
        EffectDefinition("monochrome", "Black & white"),
        EffectDefinition("caption", "Caption", listOf(EffectParameter("size", "Text size", 16f, 72f, 36f)), acceptsText = true),
    )
    fun definition(id: String): EffectDefinition = definitions.singleOrNull { it.id == id }
        ?: throw IllegalArgumentException("Unknown effect '$id'. Update the app before opening this project.")

    fun validate(spec: EffectSpec) {
        val definition = definition(spec.type)
        require(spec.values.keys == definition.parameters.map { it.key }.toSet()) { "Invalid parameters for ${spec.type}" }
        definition.parameters.forEach { parameter ->
            val value = spec.values.getValue(parameter.key)
            require(value.isFinite() && value in parameter.min..parameter.max) { "${parameter.label} is out of range" }
        }
        require(if (definition.acceptsText) spec.text.length <= 200 else spec.text.isEmpty()) { "Invalid effect text" }
    }
}
