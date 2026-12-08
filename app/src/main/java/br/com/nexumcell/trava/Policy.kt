package br.com.nexumcell.trava

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.app.admin.FactoryResetProtectionPolicy
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.telecom.TelecomManager
import android.util.Log
import org.json.JSONObject

/** Tudo que depende de ser Device Owner fica aqui. */
object Policy {
    private const val TAG = "NexumPolicy"

    private val RESTRICOES = listOf(
        UserManager.DISALLOW_FACTORY_RESET,      // não restaura de fábrica pelas Configurações
        UserManager.DISALLOW_SAFE_BOOT,          // não entra em modo de segurança
        UserManager.DISALLOW_DEBUGGING_FEATURES, // sem opções de desenvolvedor / ADB
        UserManager.DISALLOW_ADD_USER,           // não cria outro usuário
        UserManager.DISALLOW_CONFIG_DATE_TIME    // não volta a data para "fugir" do vencimento
    )

    fun dpm(ctx: Context): DevicePolicyManager = ctx.getSystemService(DevicePolicyManager::class.java)
    fun admin(ctx: Context) = ComponentName(ctx, AdminReceiver::class.java)
    fun isOwner(ctx: Context): Boolean = try { dpm(ctx).isDeviceOwnerApp(ctx.packageName) } catch (e: Exception) { false }

    fun adminAtivo(ctx: Context): Boolean = try { dpm(ctx).isAdminActive(admin(ctx)) } catch (e: Exception) { false }
    fun sobreposicao(ctx: Context): Boolean = Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(ctx)
    /** Instalado por link: precisa do administrador comum ativo. */
    fun linkOk(ctx: Context): Boolean = !isOwner(ctx) && Store(ctx).modoLink && adminAtivo(ctx)
    fun modo(ctx: Context): String = if (isOwner(ctx)) "qr" else if (Store(ctx).modoLink) "link" else "nenhum"

    /** Bateria livre da otimização (o monitor não é morto pelo sistema). */
    fun bateriaLivre(ctx: Context): Boolean = Build.VERSION.SDK_INT < 23 ||
        (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

    /** FRP realmente aplicado (protege contra reset pelos botões/recovery). Só no modo dono (QR) + Android 11+. */
    fun frpOk(ctx: Context): Boolean {
        if (!isOwner(ctx) || Build.VERSION.SDK_INT < 30) return false
        val f = Store(ctx).frpAplicado
        return f.isNotEmpty() && f != "x"
    }

    /** Um item do diagnóstico de instalação. critico = enquanto não ok, a proteção não está completa. */
    data class DiagItem(val titulo: String, val ok: Boolean, val critico: Boolean, val dica: String)

    /**
     * Diagnóstico da instalação: estado de cada proteção, para o app mostrar ao vendedor
     * (itens 1 e 5) e para o portal saber se o aparelho está protegido (item 2).
     */
    fun diagnostico(ctx: Context): List<DiagItem> {
        val st = Store(ctx)
        val owner = isOwner(ctx)
        val admin = adminAtivo(ctx)
        val temContrato = st.configurado && st.cache() != null
        val l = mutableListOf<DiagItem>()
        l.add(DiagItem("Controle do aparelho", owner || (st.modoLink && admin), true,
            if (owner) "Instalado como dono do aparelho." else "Ative o administrador do NexumCell ou reinstale pelo QR."))
        l.add(DiagItem("Contrato carregado", temContrato, true,
            "Conecte o aparelho à internet para o contrato baixar."))
        l.add(DiagItem("Sincronizou com a loja", st.ultimoSyncOk > 0, false,
            "Conecte à internet pelo menos uma vez."))
        if (owner || Build.VERSION.SDK_INT >= 30) l.add(DiagItem("Proteção contra reset (FRP)", frpOk(ctx), owner,
            if (!owner) "Disponível só na instalação pelo QR." else "A loja precisa preencher a conta Google (FRP) no portal e reinstalar."))
        l.add(DiagItem("Bateria sem otimização", bateriaLivre(ctx), false,
            "Deixe o app livre da economia de bateria para o monitor não parar."))
        return l
    }

    /** Quantas proteções críticas ainda faltam. 0 = instalação protegida. */
    fun pendenciasCriticas(ctx: Context): Int = diagnostico(ctx).count { it.critico && !it.ok }

    private inline fun tenta(nome: String, f: () -> Unit) {
        try { f() } catch (e: Throwable) { Log.w(TAG, "$nome: ${e.message}") }
    }

    /** Aplicado uma vez, logo após a instalação pelo QR code (e reaplicado a cada boot). */
    fun aplicarBase(ctx: Context) {
        if (!isOwner(ctx)) return
        val dpm = dpm(ctx); val a = admin(ctx)
        RESTRICOES.forEach { r -> tenta("restricao $r") { dpm.addUserRestriction(a, r) } }
        tenta("uninstallBlocked") { dpm.setUninstallBlocked(a, ctx.packageName, true) }
        // Android 11+: impede "Forçar parada" e "Limpar armazenamento/dados" do app nas
        // Configurações (o setUninstallBlocked sozinho não cobre isso). Mantém o monitor
        // sempre vivo e o estado da trava intacto — o cliente não consegue "matar" nem zerar o app.
        if (Build.VERSION.SDK_INT >= 30) tenta("userControlDisabled") {
            dpm.setUserControlDisabledPackages(a, listOf(ctx.packageName))
        }
        tenta("perm phone") {
            dpm.setPermissionGrantState(a, ctx.packageName, Manifest.permission.READ_PHONE_STATE, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
        if (Build.VERSION.SDK_INT >= 33) tenta("perm notif") {
            dpm.setPermissionGrantState(a, ctx.packageName, Manifest.permission.POST_NOTIFICATIONS, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            dpm.setPermissionGrantState(a, ctx.packageName, Manifest.permission.ACCESS_FINE_LOCATION, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            dpm.setPermissionGrantState(a, ctx.packageName, Manifest.permission.ACCESS_COARSE_LOCATION, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
        if (Build.VERSION.SDK_INT >= 30) tenta("autoTime") { dpm.setAutoTimeEnabled(a, true) }
        else tenta("autoTimeRequired") { @Suppress("DEPRECATION") dpm.setAutoTimeRequired(a, true) }
        tenta("lockTaskPackages") { dpm.setLockTaskPackages(a, pacotesPermitidos(ctx)) }
        if (Build.VERSION.SDK_INT >= 28) tenta("lockTaskFeatures") {
            // Permite menu de desligar e a tela de bloqueio (senha) do próprio Android.
            dpm.setLockTaskFeatures(a, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD)
        }
    }

    /** App próprio + discador/chamadas, para manter ligações de emergência e para a loja. */
    private fun pacotesPermitidos(ctx: Context): Array<String> {
        val l = mutableListOf(ctx.packageName)
        try { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { l.add(it) } } catch (e: Exception) {}
        l.addAll(listOf(
            "com.android.server.telecom", "com.android.phone", "com.android.dialer", "com.android.incallui",
            "com.google.android.dialer", "com.samsung.android.dialer", "com.samsung.android.incallui",
            "com.android.emergency", "com.motorola.dialer", "com.miui.securitycenter"
        ))
        // apps de banco: o cliente consegue pagar mesmo com o aparelho bloqueado
        try { l.addAll(Bancos.pacotes(ctx)) } catch (e: Exception) { }
        return l.distinct().toTypedArray()
    }

    fun travar(ctx: Context, motivo: String) {
        val st = Store(ctx)
        val jaEstava = st.travado
        st.motivo = motivo
        st.travado = true
        // sem Device Owner (link): apaga a tela na hora do bloqueio; ao acender, a tela de bloqueio já está por cima
        if (!jaEstava && !isOwner(ctx) && adminAtivo(ctx)) tenta("lockNow") { dpm(ctx).lockNow() }
        if (isOwner(ctx)) {
            val dpm = dpm(ctx); val a = admin(ctx)
            tenta("lockTaskPackages") { dpm.setLockTaskPackages(a, pacotesPermitidos(ctx)) }
            setHome(ctx, true)
            tenta("preferredHome") {
                val f = IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT)
                }
                dpm.addPersistentPreferredActivity(a, f, ComponentName(ctx.packageName, "${ctx.packageName}.LockHome"))
            }
            tenta("statusBar") { dpm.setStatusBarDisabled(a, true) }
            // Android 12+: desliga o sinal de dados do USB enquanto bloqueado — ninguém pluga no
            // computador para tentar mexer. O carregamento continua. Religa ao liberar/remover.
            if (Build.VERSION.SDK_INT >= 31) tenta("usbData off") {
                if (dpm.canUsbDataSignalingBeDisabled()) dpm.setUsbDataSignalingEnabled(false)
            }
        }
        if (!jaEstava) GoogleLock.travar(ctx)
        abrirTela(ctx)
    }

    fun liberar(ctx: Context) {
        val st = Store(ctx)
        if (st.travado) GoogleLock.liberar(ctx)
        st.travado = false
        st.motivo = ""
        if (isOwner(ctx)) {
            val dpm = dpm(ctx); val a = admin(ctx)
            tenta("clearPreferred") { dpm.clearPackagePersistentPreferredActivities(a, ctx.packageName) }
            tenta("statusBar") { dpm.setStatusBarDisabled(a, false) }
            // religa o sinal de dados do USB ao liberar o aparelho
            if (Build.VERSION.SDK_INT >= 31) tenta("usbData on") {
                if (dpm.canUsbDataSignalingBeDisabled()) dpm.setUsbDataSignalingEnabled(true)
            }
        }
        setHome(ctx, false)
        TravaTela.esconder(ctx)
        // A LockActivity percebe travado=false em até 3 s e se fecha (stopLockTask).
    }

    fun abrirTela(ctx: Context) {
        tenta("abrirTela") {
            ctx.startActivity(Intent(ctx, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        // Realme, Xiaomi, Oppo etc. bloqueiam abrir tela em segundo plano: a sobreposição garante o bloqueio
        if (!isOwner(ctx)) TravaTela.mostrar(ctx)
    }

    private fun setHome(ctx: Context, on: Boolean) {
        tenta("alias") {
            ctx.packageManager.setComponentEnabledSetting(
                ComponentName(ctx.packageName, "${ctx.packageName}.LockHome"),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }

    /**
     * Proteção contra reset pelo recovery (botões): após formatar, o aparelho só passa
     * da tela inicial com uma das contas Google da loja. "contas" = IDs numéricos das contas.
     */
    fun aplicarFrp(ctx: Context, contasBrutas: List<String>) {
        if (!isOwner(ctx)) return
        val st = Store(ctx)
        // O FRP só aceita o ID numérico da conta Google (ex.: 1012345678901234567890). E-mail não funciona:
        // antes o app "aplicava" o e-mail, marcava como protegido e o aparelho continuava saindo no hard reset.
        val contas = contasBrutas.map { it.trim() }.filter { it.length >= 10 && it.all(Char::isDigit) }
        val chave = contas.joinToString(",")
        if (chave == st.frpAplicado) return
        val dpm = dpm(ctx); val a = admin(ctx)
        var ok = contas.isEmpty()
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val pol = if (contas.isEmpty()) null else FactoryResetProtectionPolicy.Builder()
                    .setFactoryResetProtectionAccounts(contas)
                    .setFactoryResetProtectionEnabled(true)
                    .build()
                dpm.setFactoryResetProtectionPolicy(a, pol)
                // confere de volta: só conta como protegido se o Android gravou as mesmas contas
                ok = try {
                    val lida = dpm.getFactoryResetProtectionPolicy(a)
                    contas.isEmpty() || (lida != null && lida.isFactoryResetProtectionEnabled && lida.factoryResetProtectionAccounts.containsAll(contas))
                } catch (e: Throwable) { true } // aparelho não deixa ler: confia no que foi gravado
            } catch (e: Throwable) { Log.w(TAG, "frpPolicy: ${e.message}") }
        }
        try {
            val b = Bundle()
            if (contas.isNotEmpty()) b.putStringArray("factoryResetProtectionAdmin", contas.toTypedArray())
            dpm.setApplicationRestrictions(a, "com.google.android.gms", b)
            ctx.sendBroadcast(Intent("com.google.android.gms.auth.FRP_CONFIG_CHANGED")
                .setPackage("com.google.android.gms")
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
            if (Build.VERSION.SDK_INT < 30) ok = true
        } catch (e: Throwable) { Log.w(TAG, "frpLegacy: ${e.message}") }
        // só marca como protegido se deu certo — senão o painel mostra "Vulnerável a reset" e tenta de novo no próximo sync
        st.frpAplicado = if (ok) chave else ""
    }

    /** Redes sociais, vídeo e jogos populares: bloqueados na etapa "funções limitadas". WhatsApp, banco e ligações continuam. */
    private val APPS_PARCIAL = listOf(
        "com.instagram.android", "com.instagram.lite", "com.facebook.katana", "com.facebook.lite",
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go",
        "com.kwai.video", "com.kwai.bulldog", "com.google.android.youtube", "com.netflix.mediaclient",
        "com.twitter.android", "com.snapchat.android", "com.pinterest", "com.spotify.music",
        "com.dts.freefireth", "com.dts.freefiremax", "com.roblox.client", "com.tencent.ig", "com.supercell.clashroyale"
    )

    fun parcial(ctx: Context, on: Boolean, d: JSONObject?) {
        if (!isOwner(ctx) || Build.VERSION.SDK_INT < 24) return
        val st = Store(ctx); val dpm = dpm(ctx); val a = admin(ctx)
        val antes = st.suspensos.split(",").filter { it.isNotEmpty() }
        if (!on) {
            if (antes.isNotEmpty()) tenta("unsuspend") { dpm.setPackagesSuspended(a, antes.toTypedArray(), false) }
            st.suspensos = ""; return
        }
        val extras = d?.optString("appsParcial").orEmpty().split(",", ";", " ", "\n").map { it.trim() }.filter { it.contains('.') }
        val instalados = (APPS_PARCIAL + extras).distinct().filter { pkg ->
            pkg != ctx.packageName && try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }
        }
        val novos = instalados.toSet()
        val soltar = antes.filter { it !in novos }
        if (soltar.isNotEmpty()) tenta("unsuspend") { dpm.setPackagesSuspended(a, soltar.toTypedArray(), false) }
        if (instalados.isNotEmpty()) tenta("suspend") { dpm.setPackagesSuspended(a, instalados.toTypedArray(), true) }
        st.suspensos = instalados.joinToString(",")
    }

    /**
     * Proteções extras contra burlar a trava. Cada uma pode ser desligada pelo Dono no painel
     * (campos bloquearAviao, bloquearVpn, bloquearFontes, bloquearUsb no documento do aparelho; padrão "sim").
     */
    @Volatile var protecoesAtivas: String = ""

    private fun extras(d: JSONObject?): List<Pair<String, Boolean>> {
        val on = { k: String -> d != null && d.optString(k, "sim") != "nao" }
        val l = mutableListOf<Pair<String, Boolean>>()
        if (Build.VERSION.SDK_INT >= 28) l.add(UserManager.DISALLOW_AIRPLANE_MODE to on("bloquearAviao"))
        l.add(UserManager.DISALLOW_CONFIG_VPN to on("bloquearVpn"))
        l.add(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES to on("bloquearFontes"))
        if (Build.VERSION.SDK_INT >= 29) l.add(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY to on("bloquearFontes"))
        l.add(UserManager.DISALLOW_USB_FILE_TRANSFER to on("bloquearUsb"))
        return l
    }

    fun protecoes(ctx: Context, d: JSONObject?) {
        if (!isOwner(ctx)) return
        val dpm = dpm(ctx); val a = admin(ctx)
        // não prende o cliente em modo avião: só bloqueia o botão quando o modo avião estiver desligado
        val aviaoLigado = try { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) == 1 } catch (e: Exception) { false }
        val ativas = mutableListOf<String>()
        extras(d).forEach { (r, ligar) ->
            val efetivo = ligar && !(r == UserManager.DISALLOW_AIRPLANE_MODE && aviaoLigado)
            tenta("extra $r") { if (efetivo) dpm.addUserRestriction(a, r) else dpm.clearUserRestriction(a, r) }
            if (efetivo) ativas.add(r.removePrefix("no_"))
        }
        protecoesAtivas = ativas.joinToString(",")
    }

    /** Contrato quitado/cancelado: remove tudo e deixa de ser administrador. */
    fun removerTudo(ctx: Context) {
        val st = Store(ctx)
        try { Knox.liberar(ctx) } catch (e: Throwable) { } // antes de deixar de ser administrador
        liberar(ctx)
        parcial(ctx, false, null)
        Agendador.cancelar(ctx)
        if (isOwner(ctx)) {
            val dpm = dpm(ctx); val a = admin(ctx)
            RESTRICOES.forEach { r -> tenta("clear $r") { dpm.clearUserRestriction(a, r) } }
            extras(null).forEach { (r, _) -> tenta("clear $r") { dpm.clearUserRestriction(a, r) } }
            st.frpAplicado = "x" // força a limpeza
            aplicarFrp(ctx, emptyList())
            tenta("lockTaskPackages") { dpm.setLockTaskPackages(a, arrayOf()) }
            tenta("uninstallBlocked") { dpm.setUninstallBlocked(a, ctx.packageName, false) }
            if (Build.VERSION.SDK_INT >= 30) tenta("userControlDisabled") { dpm.setUserControlDisabledPackages(a, emptyList()) }
            if (Build.VERSION.SDK_INT >= 31) tenta("usbData on") { if (dpm.canUsbDataSignalingBeDisabled()) dpm.setUsbDataSignalingEnabled(true) }
            tenta("clearOwner") { @Suppress("DEPRECATION") dpm.clearDeviceOwnerApp(ctx.packageName) }
        }
        GoogleLock.encerrar(ctx)
        st.finalizado = true
    }

    fun aplicar(ctx: Context, d: JSONObject, r: Resultado) {
        if (r.final) { removerTudo(ctx); return }
        val contas = d.optString("frpContas").split(",", ";", " ", "\n").map { it.trim() }.filter { it.isNotEmpty() }
        aplicarFrp(ctx, contas)
        try { Knox.proteger(ctx, d.optString("knoxChave")) } catch (e: Throwable) { }
        protecoes(ctx, d)
        parcial(ctx, r.nivel == 2, d)
        // instalado por link e o cliente desativou o administrador: bloqueia até a loja reativar
        val semAdmin = !isOwner(ctx) && Store(ctx).modoLink && Store(ctx).linkAtivadoEm > 0 && !adminAtivo(ctx)
        if (r.travar || semAdmin) travar(ctx, if (semAdmin && !r.travar) "A proteção do aparelho foi desativada. Abra o app NexumCell e ative de novo, ou procure a loja." else r.motivo) else liberar(ctx)
        try { Notificador.estado(ctx, r, d) } catch (e: Exception) { }
        try { AvisoActivity.talvezAbrir(ctx, r, d) } catch (e: Exception) { }
    }
}
