package net.ryuya_dev.oneuihometweaks

import android.util.Log
import dev.ryuya.xposedkit.AutoDeoptSession
import dev.ryuya.xposedkit.InlineDeoptimizer
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/** API 102 のフック登録と世代ごとの最適化解除をまとめる。 */
object ModernHook {
    @Volatile private var module: XposedModule? = null
    @Volatile private var systemServer = false
    @Volatile private var launcherScope: SystemUiHookScope? = null
    @Volatile private var deoptSession: AutoDeoptSession? = null
    private val hookedClasses = ThreadLocal<MutableSet<Class<*>>>()

    internal fun trackLauncherHooks(scope: SystemUiHookScope) { launcherScope = scope }

    internal fun registrationScope() = SystemUiHookScopes.bound() ?: launcherScope
    private val systemUiDeoptimized = ConcurrentHashMap.newKeySet<Executable>()

    @JvmStatic
    @JvmOverloads
    fun attach(value: XposedModule, systemServer: Boolean = false) {
        check(value.apiVersion >= XposedInterface.API_102) { "Xposed API 102 is required" }
        this.systemServer = systemServer
        module = value
        // ヒープ解放用ライブラリにも必要な APK の位置だけを設定する。ここでは読み込まない。
        net.ryuya_dev.oneuihometweaks.compat.DexKitNative.configure(value.moduleApplicationInfo)
    }

    @Synchronized
    internal fun beginDeoptSession(loader: ClassLoader, feature: String): AutoDeoptSession {
        check(!systemServer) { "system_server では第1層のみ使用できます" }
        retireDeoptSession()
        val module = requireModule()
        return AutoDeoptSession(
            module = module,
            loader = loader,
            moduleInfo = module.moduleApplicationInfo,
            moduleVersion = BuildConfig.VERSION_CODE,
            feature = feature,
            logTag = "OneUIHomeTweaks",
        ).also { deoptSession = it }
    }

    @Synchronized
    internal fun retireDeoptSession() {
        deoptSession?.retire()
        deoptSession = null
    }

    /** 世代切り替え後に古いスコープが閉じても、新しい解析を中断しない。 */
    @Synchronized
    internal fun retireDeoptSession(session: AutoDeoptSession) {
        if (deoptSession === session) retireDeoptSession()
    }

    /** このスレッドで登録に成功した宣言クラスを、入れ子の登録処理ごとに収集する。 */
    internal fun collectHookedClasses(register: () -> Unit): Set<Class<*>> {
        val previous = hookedClasses.get()
        val classes = linkedSetOf<Class<*>>()
        hookedClasses.set(classes)
        try {
            register()
            return classes
        } finally {
            if (previous == null) hookedClasses.remove() else hookedClasses.set(previous)
        }
    }

    /** 第1層はリフレクションだけを使い、呼び出し元の解析を開始しない。 */
    internal fun deoptimizeClassesLayer1(vararg classes: Class<*>): Int =
        InlineDeoptimizer.deoptimizeClasses(requireModule(), *classes, attempted = systemUiDeoptimized)

    @JvmStatic fun apiVersion(): Int = requireModule().apiVersion

    @JvmStatic
    fun frameworkDescription(): String =
        requireModule().let {
            "${it.frameworkName} ${it.frameworkVersion}"
        }

    @JvmStatic
    @Throws(ClassNotFoundException::class)
    fun findClass(name: String, loader: ClassLoader?): Class<*> =
        DexSymbols.findClass(name, false, loader)

    @JvmStatic
    fun findAndHookMethod(owner: Class<*>, name: String, vararg signature: Any?): Handle {
        val callback =
            signature.lastOrNull() as? Callback
                ?: throw IllegalArgumentException("Last argument must be a callback")
        val parameters = Array(signature.size - 1) { signature[it] as Class<*> }
        try {
            val method = owner.compatibleDeclaredMethod(name, *parameters)
            method.isAccessible = true
            return hookMethod(method, callback)
        } catch (error: NoSuchMethodException) {
            throw IllegalStateException("${owner.name}#$name signature changed", error)
        }
    }

    @JvmStatic
    fun hookMethod(executable: Executable, callback: Callback): Handle {
        return aroundMethod(executable) { chain ->
            val param = Param(chain)
            callback.before(param)
            param.proceed(chain)
            callback.after(param)
            param.resultOrThrow()
        }
    }

    fun interface Around {
        @Throws(Throwable::class) fun run(chain: XposedInterface.Chain): Any?
    }

    @JvmStatic
    fun aroundMethod(executable: Executable, around: Around): Handle {
        return aroundMethod(executable, XposedInterface.PRIORITY_DEFAULT, around = around)
    }

    internal fun aroundMethod(
        executable: Executable,
        priority: Int,
        exceptionMode: XposedInterface.ExceptionMode = XposedInterface.ExceptionMode.PROTECTIVE,
        around: Around,
    ): Handle {
        val scope = registrationScope()
        val handle = requireModule()
            .hook(executable)
            .setPriority(priority)
            .setExceptionMode(exceptionMode)
            .intercept { chain ->
                if (scope == null) around.run(chain)
                else SystemUiHookScopes.dispatch(scope, { chain.proceed() }) { around.run(chain) }
            }
        val registered = Handle { handle.unhook() }
        hookedClasses.get()?.add(executable.declaringClass)
        if (executable is Method) deoptSession?.record(executable)
        return scope?.track(registered) ?: registered
    }

    internal fun afterGenerationActivation(action: () -> Unit) {
        val scope = registrationScope()
        if (scope == null) action() else scope.afterActivation(action)
    }

    internal fun onGenerationRetired(action: () -> Unit) {
        registrationScope()?.onRetire(action)
    }

    @JvmStatic
    fun hookAllConstructors(owner: Class<*>, callback: Callback): List<Handle> =
        registerConstructors(owner) { hookMethod(it, callback) }

    @JvmStatic
    fun aroundAllConstructors(owner: Class<*>, around: Around): List<Handle> =
        registerConstructors(owner) { aroundMethod(it, around) }

    private inline fun registerConstructors(owner: Class<*>, register: (Executable) -> Handle): List<Handle> {
        val installed = mutableListOf<Handle>()
        try {
            for (constructor in owner.declaredConstructors) {
                constructor.isAccessible = true
                installed += register(constructor)
            }
            return installed
        } catch (error: Throwable) {
            installed.asReversed().forEach { runCatching { it.unhook() } }
            when (error) {
                is RuntimeException -> throw error
                is Error -> throw error
                else -> throw IllegalStateException(error)
            }
        }
    }

    @JvmStatic
    fun deoptimize(executable: Executable): Boolean {
        val session = deoptSession
        if (session == null && SystemUiHookScopes.bound() == null) return requireModule().deoptimize(executable)
        if (executable in systemUiDeoptimized) return true
        val success = if (session != null) {
            session.deoptimizeSync(listOf(executable)) > 0
        } else {
            requireModule().deoptimize(executable)
        }
        if (success) systemUiDeoptimized.add(executable)
        return success
    }

    @JvmStatic
    fun log(message: String) {
        module?.log(Log.INFO, "OneUIHomeTweaks", message)
    }

    fun interface Handle {
        fun unhook()
    }

    abstract class Callback {
        @Throws(Throwable::class) protected open fun beforeHookedMethod(param: Param) {}

        @Throws(Throwable::class) protected open fun afterHookedMethod(param: Param) {}

        internal fun before(param: Param) = beforeHookedMethod(param)

        internal fun after(param: Param) = afterHookedMethod(param)
    }

    class Param(chain: XposedInterface.Chain) {
        @JvmField val thisObject: Any? = chain.thisObject
        @JvmField val args: Array<Any?> = chain.args.toTypedArray()
        private var result: Any? = null
        private var throwable: Throwable? = null
        private var returnEarly = false
        private var extras: MutableMap<String, Any?>? = null

        fun hasThrowable(): Boolean = throwable != null

        fun getResult(): Any? = result

        fun setResult(value: Any?) {
            result = value
            throwable = null
            returnEarly = true
        }

        fun setObjectExtra(key: String, value: Any?) {
            val values = extras ?: mutableMapOf<String, Any?>().also { extras = it }
            values[key] = value
        }

        fun getObjectExtra(key: String): Any? = extras?.get(key)

        internal fun proceed(chain: XposedInterface.Chain) {
            if (returnEarly) return
            try {
                result = chain.proceed(args)
            } catch (error: Throwable) {
                throwable = error
            }
        }

        internal fun resultOrThrow(): Any? {
            throwable?.let { throw it }
            return result
        }
    }

    @JvmStatic
    private fun requireModule(): XposedModule =
        checkNotNull(module) { "Modern Xposed module is not attached" }
}
