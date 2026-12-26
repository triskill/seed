package cz.trety.seed.runtime

internal enum class RuntimeStartAdmission { IGNORE, START_ONLY, START_AND_BIND }

/** Decide service-start admission independently from Android binding operations. */
internal fun runtimeStartAdmission(
    lifecycleStarted: Boolean,
    activityDestroyed: Boolean,
    bindingPresent: Boolean,
    requestedMaintenance: Boolean,
): RuntimeStartAdmission = when {
    activityDestroyed || !lifecycleStarted -> RuntimeStartAdmission.IGNORE
    bindingPresent && requestedMaintenance -> RuntimeStartAdmission.IGNORE
    // A maintenance binding may already exist when extraction publishes Ready.
    // Deliver the normal start intent without disturbing that binding or its observers.
    bindingPresent -> RuntimeStartAdmission.START_ONLY
    else -> RuntimeStartAdmission.START_AND_BIND
}
