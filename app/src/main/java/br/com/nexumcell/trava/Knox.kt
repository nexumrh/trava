package br.com.nexumcell.trava

import android.content.Context
import android.os.Build
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Anti hard reset nos Samsung (Knox SDK, chamado por reflexão — as classes já vêm no sistema do aparelho).
 * Com a licença Knox (KPE) da loja ativada, bloqueia:
 *  - modo de recuperação e modo download pelos botões (allowFirmwareRecovery=false) → sem hard reset e sem ODIN;
 *  - restaurar de fábrica (allowFactoryReset=false), modo de segurança e modo desenvolvedor.
 * Na quitação/remoção tudo é liberado de novo ANTES de o app deixar de ser administrador.
 */
object Knox {
    private const val TAG = "NexumKnox"
    private const val ATIVAR_A_CADA = 6 * 3_600_000L

    /** Última situação, enviada no check-in: "ativo", "sem licença", "licença pendente", "erro: …", "não é Samsung". */
    @Volatile var status: String = ""
        private set

    fun samsung() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    private fun edm(ctx: Context): Any =
        Class.forName("com.samsung.android.knox.EnterpriseDeviceManager")
            .getMethod("getInstance", Context::class.java).invoke(null, ctx.applicationContext)!!

    private fun restricao(ctx: Context): Any = edm(ctx).let { it.javaClass.getMethod("getRestrictionPolicy").invoke(it)!! }

    /** Chama um método boolean(boolean) da política; devolve o resultado ou lança a exceção original. */
    private fun chama(obj: Any, nome: String, v: Boolean): Boolean {
        val m = obj.javaClass.getMethod(nome, java.lang.Boolean.TYPE)
        return try { m.invoke(obj, v) as? Boolean ?: false } catch (e: InvocationTargetException) { throw e.targetException ?: e }
    }

    private fun ativarLicenca(ctx: Context, chave: String) {
        val st = Store(ctx)
        val agora = System.currentTimeMillis()
        if (st.knoxAtivacaoEm > agora - ATIVAR_A_CADA && st.knoxChaveAtivada == chave) return
        st.knoxAtivacaoEm = agora; st.knoxChaveAtivada = chave
        try {
            val cls = Class.forName("com.samsung.android.knox.license.KnoxEnterpriseLicenseManager")
            val klm = cls.getMethod("getInstance", Context::class.java).invoke(null, ctx.applicationContext)!!
            try {
                cls.getMethod("activateLicense", String::class.java).invoke(klm, chave)
            } catch (e: NoSuchMethodException) {
                // Knox mais novo: activateLicense(chave, callback)
                val cb = Class.forName("com.samsung.android.knox.license.LicenseResultCallback")
                val proxy = Proxy.newProxyInstance(cb.classLoader, arrayOf(cb)) { _, metodo, args ->
                    if (metodo.name == "onLicenseResult") Log.i(TAG, "licença: ${args?.firstOrNull()}")
                    null
                }
                cls.getMethod("activateLicense", String::class.java, cb).invoke(klm, chave, proxy)
            }
            Log.i(TAG, "pedido de ativação da licença enviado")
        } catch (e: Throwable) { Log.w(TAG, "ativar licença: ${e.message}") }
    }

    /** Liga o anti hard reset. Chamado a cada sincronização enquanto o contrato está ativo. */
    fun proteger(ctx: Context, chave: String) {
        if (!samsung()) { status = "não é Samsung"; return }
        if (!Policy.isOwner(ctx)) { status = "sem administrador"; return }
        if (chave.isBlank()) { status = "sem licença"; return }
        try {
            val rp = restricao(ctx)
            val ok = listOf(
                chama(rp, "allowFirmwareRecovery", false),   // recuperação/download pelos botões
                chama(rp, "allowFactoryReset", false),
            )
            runCatching { chama(rp, "allowSafeMode", false) }
            runCatching { chama(rp, "allowDeveloperMode", false) }
            val bloqueado = !chama(rp, "isFirmwareRecoveryAllowed", false)
            status = if (ok.all { it } && bloqueado) "ativo" else "parcial"
            Store(ctx).knoxProtegido = true
        } catch (e: SecurityException) {
            status = "licença pendente"
            ativarLicenca(ctx, chave.trim())
        } catch (e: ClassNotFoundException) {
            status = "Knox indisponível"
        } catch (e: Throwable) {
            status = "erro: ${e.javaClass.simpleName}"
            Log.w(TAG, "proteger: ${e.message}")
        }
    }

    /** Quitação/remoção: devolve recuperação e reset de fábrica ao cliente. Nunca lança exceção. */
    fun liberar(ctx: Context) {
        val st = Store(ctx)
        if (!samsung() || !st.knoxProtegido) return
        try {
            val rp = restricao(ctx)
            runCatching { chama(rp, "allowFirmwareRecovery", true) }
            runCatching { chama(rp, "allowFactoryReset", true) }
            runCatching { chama(rp, "allowSafeMode", true) }
            runCatching { chama(rp, "allowDeveloperMode", true) }
            st.knoxProtegido = false
            status = "liberado"
        } catch (e: Throwable) { Log.w(TAG, "liberar: ${e.message}") }
    }
}
