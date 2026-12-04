package net.ryuya_dev.oneuihometweaks

import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge

/** Proof that SystemUI composes its own date and time in the status-bar clock. */
internal object ClockDateDiscovery {
    const val PROOF = "P:clock-date-v1"
    const val CLOCK = "com.android.systemui.statusbar.policy.QSClockIndicatorView"
    const val SOUND = "com.android.systemui.statusbar.policy.QSClockBellSound"

    fun resolve(dex: DexKitBridge): Boolean {
        val clock = dex.getClassData(CLOCK) ?: return false
        val sound = dex.getClassData(SOUND) ?: return false
        val update = clock.methods.singleOrNull {
            it.name == "notifyTimeChanged" && it.paramTypeNames == listOf(SOUND) &&
                it.returnTypeName == "void" && !Modifier.isStatic(it.modifiers)
        } ?: return false
        val date = clock.methods.singleOrNull {
            it.name == "getDateText" && it.paramTypeNames == listOf(SOUND) &&
                it.returnTypeName == "java.lang.String" && !Modifier.isStatic(it.modifiers)
        } ?: return false
        if (clock.methods.none {
            it.name == "onAttachedToWindow" && it.paramTypeNames.isEmpty() &&
                it.returnTypeName == "void" && !Modifier.isStatic(it.modifiers)
        }) return false
        if (clock.fields.none {
            it.name == "lastQSClockBellSound" && it.typeName == SOUND && !Modifier.isStatic(it.modifiers)
        }) return false
        val stringFields = sound.fields.filter {
            it.typeName == "java.lang.String" && !Modifier.isStatic(it.modifiers)
        }.map { it.name }
        if (!stringFields.containsAll(listOf("TimeText", "TimeContentDescription"))) return false
        return update.invokes.any { it.descriptor == date.descriptor } &&
            update.usingFields.any {
                it.field.declaredClassName == CLOCK && it.field.name == "lastQSClockBellSound"
            }
    }
}
