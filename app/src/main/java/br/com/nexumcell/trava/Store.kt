package br.com.nexumcell.trava

import android.content.Context
import android.os.PersistableBundle
import org.json.JSONObject

/** Dados persistidos no aparelho (SharedPreferences). */
class Store(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("nexumcell", Context.MODE_PRIVATE)

    private fun s(k: String) = p.getString(k, "") ?: ""
    private fun ps(k: String, v: String) = p.edit().putString(k, v).commit()
    private fun l(k: String) = p.getLong(k, 0L)
    private fun pl(k: String, v: Long) = p.edit().putLong(k, v).commit()

    // Recebidos no QR code (admin extras)
    var token: String
        get() = s("token")
        set(v) { ps("token", v) }
    var apiKey: String
        get() = s("apiKey")
        set(v) { ps("apiKey", v) }
    var projectId: String
        get() = s("projectId")
        set(v) { ps("projectId", v) }

    // Anti hard reset Samsung (Knox SDK)
    var knoxAtivacaoEm: Long
        get() = l("knoxAtivacaoEm")
        set(v) { pl("knoxAtivacaoEm", v) }
    var knoxChaveAtivada: String
        get() = s("knoxChaveAtivada")
        set(v) { ps("knoxChaveAtivada", v) }
    var knoxProtegido: Boolean
        get() = p.getBoolean("knoxProtegido", false)
        set(v) { p.edit().putBoolean("knoxProtegido", v).commit() }

    // Instalado pelo Samsung Knox (KME): segredo do perfil e endereço do servidor para religar após reset
    var kme: String
        get() = s("kme")
        set(v) { ps("kme", v) }
    var servidorKme: String
        get() = s("servidorKme")
        set(v) { ps("servidorKme", v) }

    // Instalado por link (sem QR): administrador comum + sobreposição, proteção reduzida
    var modoLink: Boolean
        get() = p.getBoolean("modoLink", false)
        set(v) { p.edit().putBoolean("modoLink", v).commit() }
    var linkAtivadoEm: Long
        get() = l("linkAtivadoEm")
        set(v) { pl("linkAtivadoEm", v) }
    var autostartPedido: Boolean
        get() = p.getBoolean("autostartPedido", false)
        set(v) { p.edit().putBoolean("autostartPedido", v).commit() }
    var adminRemovidoEm: Long
        get() = l("adminRemovidoEm")
        set(v) { pl("adminRemovidoEm", v) }

    // Autenticação anônima no Firebase
    var idToken: String
        get() = s("idToken")
        set(v) { ps("idToken", v) }
    var refreshToken: String
        get() = s("refreshToken")
        set(v) { ps("refreshToken", v) }
    var idTokenExp: Long
        get() = l("idTokenExp")
        set(v) { pl("idTokenExp", v) }

    // Último estado conhecido do contrato (permite travar sem internet)
    var cacheJson: String
        get() = s("cache")
        set(v) { ps("cache", v) }
    var ultimoSyncOk: Long
        get() = l("ultimoSyncOk")
        set(v) { pl("ultimoSyncOk", v) }
    // Quando a tela "Configurando…" começou (para detectar instalação travada).
    var configDesde: Long
        get() = l("configDesde")
        set(v) { pl("configDesde", v) }

    // Estado local da trava
    var travado: Boolean
        get() = p.getBoolean("travado", false)
        set(v) { p.edit().putBoolean("travado", v).commit() }
    var motivo: String
        get() = s("motivo")
        set(v) { ps("motivo", v) }
    var frpAplicado: String
        get() = s("frpAplicado")
        set(v) { ps("frpAplicado", v) }
    var ultimoCheckin: Long
        get() = l("ultimoCheckin")
        set(v) { pl("ultimoCheckin", v) }
    var ultimoEstado: String
        get() = s("ultimoEstado")
        set(v) { ps("ultimoEstado", v) }
    var ultimaChecagemUpdate: Long
        get() = l("ultimaChecagemUpdate")
        set(v) { pl("ultimaChecagemUpdate", v) }
    /** atualizadoEm da última mensagem do suporte já avisada (para não repetir a notificação). */
    var suporteAvisadoEm: Long
        get() = l("suporteAvisadoEm")
        set(v) { pl("suporteAvisadoEm", v) }
    var avisosEnviados: String
        get() = s("avisosEnviados")
        set(v) { ps("avisosEnviados", v) }
    // Apps suspensos na etapa "funções limitadas" (para liberar depois)
    var suspensos: String
        get() = p.getString("suspensos", "") ?: ""
        set(v) { p.edit().putString("suspensos", v).apply() }

    // Código de liberação sem internet: segredo só do aparelho (a loja lê pelo painel em chavesTrava/{token})
    var segredo: String
        get() {
            var v = s("segredo")
            if (v.isEmpty()) {
                val b = ByteArray(32); java.security.SecureRandom().nextBytes(b)
                v = b.joinToString("") { "%02x".format(it) }; ps("segredo", v)
            }
            return v
        }
        set(v) { ps("segredo", v) }
    var chaveEnviada: Boolean
        get() = p.getBoolean("chaveEnviada", false)
        set(v) { p.edit().putBoolean("chaveEnviada", v).commit() }
    var codigosUsados: String
        get() = s("codigosUsados")
        set(v) { ps("codigosUsados", v) }
    var liberadoLocalAte: Long
        get() = l("liberadoLocalAte")
        set(v) { pl("liberadoLocalAte", v) }
    var errosCodigo: Long
        get() = l("errosCodigo")
        set(v) { pl("errosCodigo", v) }
    var codigoBloqueadoAte: Long
        get() = l("codigoBloqueadoAte")
        set(v) { pl("codigoBloqueadoAte", v) }
    /** quantas vezes o código sem internet já foi bloqueado seguidas (a espera dobra a cada vez) */
    var bloqueiosCodigo: Long
        get() = l("bloqueiosCodigo")
        set(v) { pl("bloqueiosCodigo", v) }

    // Chip que estava no aparelho (para detectar troca)
    var chipBase: String
        get() = s("chipBase")
        set(v) { ps("chipBase", v) }
    /** desde quando o aparelho está sem nenhum chip (0 = tem chip) — remoção do chip conta como troca */
    var semChipDesde: Long
        get() = l("semChipDesde")
        set(v) { pl("semChipDesde", v) }
    /** Último pedido de localização já respondido (cada pedido do painel é atendido uma vez só). */
    var localPedidoFeito: String
        get() = s("localPedidoFeito")
        set(v) { ps("localPedidoFeito", v) }

    // Notificação instantânea (Firebase Cloud Messaging)
    var pushToken: String
        get() = s("pushToken")
        set(v) { ps("pushToken", v) }
    var fcmAppId: String
        get() = s("fcmAppId")
        set(v) { ps("fcmAppId", v) }
    var fcmSender: String
        get() = s("fcmSender")
        set(v) { ps("fcmSender", v) }

    // Relógio confiável (Relogio.kt) e aviso diário em tela cheia
    var relogioMax: Long
        get() = l("relogioMax")
        set(v) { pl("relogioMax", v) }
    var relogioDif: Long
        get() = l("relogioDif")
        set(v) { pl("relogioDif", v) }
    var relogioVoltouEm: Long
        get() = l("relogioVoltouEm")
        set(v) { pl("relogioVoltouEm", v) }
    /** Nome do computador que instalou a trava pelo cabo USB (vem no link de ativação). */
    var instaladoPc: String
        get() = s("instaladoPc")
        set(v) { ps("instaladoPc", v) }
    var avisoTelaDia: String
        get() = s("avisoTelaDia")
        set(v) { ps("avisoTelaDia", v) }

    var finalizado: Boolean
        get() = p.getBoolean("finalizado", false)
        set(v) { p.edit().putBoolean("finalizado", v).commit() }

    // bloqueado: até quando o cliente pode ficar fora da tela (app do banco / app NexumCell) sem ela voltar
    var saidaAte: Long
        get() = l("saidaAte")
        set(v) { pl("saidaAte", v) }


    val configurado: Boolean get() = token.isNotEmpty() && apiKey.isNotEmpty() && projectId.isNotEmpty()

    fun salvarExtras(b: PersistableBundle?) {
        if (b == null) return
        b.getString("token")?.takeIf { it.isNotBlank() }?.let { token = it }
        b.getString("apiKey")?.takeIf { it.isNotBlank() }?.let { apiKey = it }
        b.getString("projectId")?.takeIf { it.isNotBlank() }?.let { projectId = it }
        b.getString("kme")?.takeIf { it.isNotBlank() }?.let { kme = it }
        b.getString("servidor")?.takeIf { it.isNotBlank() }?.let { servidorKme = it.trim().trimEnd('/') }
    }

    // suporte: momento em que o cliente foi passado da assistente para o atendente humano
    var suporteHumanoEm: Long
        get() = l("suporteHumanoEm")
        set(v) { pl("suporteHumanoEm", v) }

    // aviso "sem internet" da tela inicial: some depois do Entendido
    var avisoOfflineVisto: Boolean
        get() = p.getBoolean("avisoOfflineVisto", false)
        set(v) { p.edit().putBoolean("avisoOfflineVisto", v).commit() }

    fun cache(): JSONObject? {
        val c = cacheJson
        if (c.isEmpty()) return null
        return try { JSONObject(c) } catch (e: Exception) { null }
    }
}
