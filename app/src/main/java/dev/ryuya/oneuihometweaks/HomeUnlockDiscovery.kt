package dev.ryuya.oneuihometweaks

import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge

/** Identifies the stock post-unlock animation and the View captured by its own listener. */
internal object HomeUnlockDiscovery {
    const val RULE = "home-unlock-motion-v1"
    const val CONTROLLER_PARENT =
        "com.android.systemui.shared.system.smartspace.ILauncherUnlockAnimationController\$Stub"

    fun resolve(dex: DexKitBridge): Map<String, String?> {
        val controller = dex.findMethod {
            matcher { usingStrings("playUnlockAnimation user not unlocked") }
        }.filter {
            it.name == "playUnlockAnimation" &&
                it.paramTypeNames == listOf("boolean", "long", "long") && it.returnTypeName == "void" &&
                !Modifier.isStatic(it.modifiers) && it.declaredClass?.superClass?.name == CONTROLLER_PARENT
        }.singleOrNull()?.declaredClass ?: return emptyMap()

        val animation = controller.methods.filter {
            it.paramTypeNames == listOf("android.view.View", "long", "long") && it.returnTypeName == "void" &&
                !Modifier.isStatic(it.modifiers) && "playSpringAnimation " in it.usingStrings &&
                it.invokes.any { call ->
                    call.declaredClassName == "android.animation.ValueAnimator" &&
                        call.name == "start" && call.paramTypeNames.isEmpty() && call.returnTypeName == "void"
                }
        }.singleOrNull() ?: return emptyMap()

        val listener = animation.invokes.filter {
            it.name == "<init>" && it.paramTypeNames.firstOrNull() == "android.view.View" &&
                it.declaredClass?.superClass?.name == "android.animation.AnimatorListenerAdapter"
        }.singleOrNull()?.declaredClass ?: return emptyMap()
        val start = listener.methods.filter {
            it.name == "onAnimationStart" &&
                it.paramTypeNames == listOf("android.animation.Animator", "boolean") &&
                it.returnTypeName == "void" && !Modifier.isStatic(it.modifiers) &&
                "unlockAnimationStart" in it.usingStrings
        }.singleOrNull() ?: return emptyMap()
        val root = start.usingFields.map { it.field }.distinctBy { it.descriptor }.filter {
            it.declaredClassName == listener.name && it.typeName == "android.view.View" &&
                !Modifier.isStatic(it.modifiers)
        }.singleOrNull() ?: return emptyMap()

        return mapOf("controller" to controller.name, "start" to animation.name,
            "listener" to listener.name, "root" to root.name)
    }
}
