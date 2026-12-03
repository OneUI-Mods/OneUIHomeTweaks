package net.ryuya_dev.oneuihometweaks

import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.MethodData

/** Identifies the stock post-unlock animation and the View captured by its own listener. */
internal object HomeUnlockDiscovery {
    const val RULE = "home-unlock-motion-v2"
    const val CONTROLLER_PARENT =
        "com.android.systemui.shared.system.smartspace.ILauncherUnlockAnimationController\$Stub"

    fun resolve(dex: DexKitBridge): Map<String, String?> {
        val entry = dex.findMethod {
            matcher { usingStrings("playUnlockAnimation user not unlocked") }
        }.filter {
            it.name == "playUnlockAnimation" &&
                it.paramTypeNames == listOf("boolean", "long", "long") && it.returnTypeName == "void" &&
                !Modifier.isStatic(it.modifiers) && it.declaredClass?.superClass?.name == CONTROLLER_PARENT
        }.singleOrNull() ?: return emptyMap()
        val controller = entry.declaredClass ?: return emptyMap()

        val direct = controller.methods.singleOrNull {
            it.paramTypeNames == listOf("android.view.View", "long", "long") && it.returnTypeName == "void" &&
                !Modifier.isStatic(it.modifiers) && "playSpringAnimation " in it.usingStrings && it.startsAnimator()
        }
        val animation = direct ?: entry.invokes.asSequence()
            .filter { it.name == "<init>" }
            .mapNotNull { it.declaredClass }
            .distinctBy { it.name }
            .flatMap { it.methods.asSequence() }
            .filter {
                it.paramTypeNames == listOf("java.lang.Object") && it.returnTypeName == "java.lang.Object" &&
                    !Modifier.isStatic(it.modifiers) && "rootView is null" in it.usingStrings &&
                    "playSpringAnimation" in it.usingStrings && it.startsAnimator()
            }.toList().singleOrNull() ?: return emptyMap()

        val listener = animation.invokes.filter {
            it.name == "<init>" && "android.view.View" in it.paramTypeNames &&
                it.declaredClass?.superClass?.name == "android.animation.AnimatorListenerAdapter"
        }.singleOrNull()?.declaredClass ?: return emptyMap()
        val start = listener.methods.filter {
            it.name == "onAnimationStart" &&
                it.paramTypeNames == listOf("android.animation.Animator", "boolean") &&
                it.returnTypeName == "void" && !Modifier.isStatic(it.modifiers) &&
                if (direct != null) "unlockAnimationStart" in it.usingStrings
                else "onAnimationStart" in it.usingStrings && it.usingFields.any { use ->
                    use.field.name == "UNLOCK_ENTRANCE_ANIMATION" &&
                        use.field.declaredClassName == "com.honeyspace.common.performance.JankWrapper\$CUJ"
                }
        }.singleOrNull() ?: return emptyMap()
        val root = start.usingFields.map { it.field }.distinctBy { it.descriptor }.filter {
            it.declaredClassName == listener.name && it.typeName == "android.view.View" &&
                !Modifier.isStatic(it.modifiers)
        }.singleOrNull() ?: return emptyMap()

        return mapOf("controller" to controller.name, "start" to direct?.name,
            "listener" to listener.name, "root" to root.name)
    }

    private fun MethodData.startsAnimator() = invokes.any { call ->
        call.declaredClassName == "android.animation.ValueAnimator" && call.name == "start" &&
            call.paramTypeNames.isEmpty() && call.returnTypeName == "void"
    }
}
