package dev.fluwy.app.agent


/**
 * Limites dos workers (multi_agents e exército) sem teto artificial. Puro (JVM).
 *
 * diag11: "orçamento configurado de 2000 tokens por worker" — o modelo pedia budget_tokens baixo e o app aceitava
 * (coerceIn 2000..12000), além de um teto fixo de 15 min. Agora: ilimitado por padrão; quando configurado, nunca abaixo
 * do piso derivado da janela de contexto do modelo e do limite de saída do provedor; tempo só cai por INATIVIDADE.
 */
object WorkerLimits {
    /** Sem progresso (tokens, itens, ferramentas) por esse tempo → worker encerrado. Configurável nas Configurações. */
    const val DEFAULT_IDLE_MIN = 10
    /** Passos por execução do worker: alto o bastante para não ser o limite real (a inatividade é). */
    const val MAX_STEPS = 1000
    private const val DEFAULT_OUTPUT = 16_000

    /** Piso do orçamento: uma janela de contexto inteira ou 8 respostas máximas do provedor, o que for maior. */
    fun floor(contextWindow: Int?, outputLimit: Int?): Long =
        maxOf((contextWindow ?: 0).toLong(), (outputLimit ?: DEFAULT_OUTPUT).toLong() * 8)

    /**
     * Orçamento de tokens por worker: null = ilimitado. [requested] (do modelo) e [configured] (do usuário; 0 = ilimitado)
     * só valem se >0 e nunca ficam abaixo do [floor]. O pedido do modelo só é aceito se o usuário configurou um orçamento.
     */
    fun budget(requested: Int?, configured: Long, contextWindow: Int?, outputLimit: Int?): Long? {
        if (configured <= 0) return null
        val want = requested?.takeIf { it > 0 }?.toLong()?.coerceAtMost(configured) ?: configured
        return want.coerceAtLeast(floor(contextWindow, outputLimit))
    }

    fun label(budget: Long?): String = budget?.let { "orçamento de $it tokens por worker" } ?: "sem limite de tokens"

    fun idleMs(minutes: Int): Long = (if (minutes <= 0) DEFAULT_IDLE_MIN else minutes).toLong() * 60_000L
}

/** Detecta worker parado: o "progresso" (tokens + itens) não muda por [timeoutMs]. Esperar aprovação do usuário não conta. */
class IdleWatch(private val timeoutMs: Long, now: Long) {
    private var last = Long.MIN_VALUE
    private var changedAt = now
    /** true = ocioso demais. */
    fun observe(progress: Long, now: Long, waitingUser: Boolean = false): Boolean {
        if (progress != last || waitingUser) { last = progress; changedAt = now; return false }
        return now - changedAt >= timeoutMs
    }
}

/**
 * Concorrência adaptativa das chamadas ao modelo dos workers: 429 reduz pela metade (mín. 1); sucessos seguidos
 * devolvem uma vaga por vez até [max]. Em vez de falhar, o worker espera a vaga.
 */
class AdaptiveConcurrency(val max: Int) {
    @Volatile var limit: Int = max.coerceAtLeast(1); private set
    @Volatile var inFlight: Int = 0; private set
    private var okStreak = 0

    fun tryAcquire(): Boolean = synchronized(this) { if (inFlight < limit) { inFlight++; true } else false }
    fun release() = synchronized(this) { if (inFlight > 0) inFlight-- }
    fun onRateLimit() = synchronized(this) { limit = (limit / 2).coerceAtLeast(1); okStreak = 0 }
    fun onSuccess() = synchronized(this) { if (++okStreak >= 3 && limit < max) { limit++; okStreak = 0 } }

    suspend fun <T> withSlot(block: suspend () -> T): T {
        while (!tryAcquire()) kotlinx.coroutines.delay(250)
        try { return block() } finally { release() }
    }

    /** Backoff do 429 para worker: Retry-After do provedor quando houver; senão exponencial até 2 min. */
    fun backoffMs(attempt: Int, retryAfterMs: Long?): Long =
        retryAfterMs?.takeIf { it > 0 }?.coerceAtMost(300_000) ?: (2_000L shl (attempt - 1).coerceIn(0, 6)).coerceAtMost(120_000)
}

/**
 * Ferramentas do worker = as do agente geral (mesmo registro, schemas, skills, API Hub, conectores, browser, workspace,
 * memória e acesso ao aparelho). Só a CRIAÇÃO recursiva de workers é recusada em tempo de execução (o schema é o mesmo).
 */
object WorkerToolAccess {
    data class Flags(val allowMultiAgent: Boolean, val allowDeviceTools: Boolean, val squadFilter: Boolean)
    val RECURSIVE = setOf("multi_agents", "build_team")

    /** [limitedFlow] = execução com teto que não é worker (nó Agente dos fluxos). */
    fun flags(worker: Boolean, limitedFlow: Boolean): Flags =
        if (worker) Flags(allowMultiAgent = true, allowDeviceTools = true, squadFilter = false)
        else Flags(allowMultiAgent = !limitedFlow, allowDeviceTools = !limitedFlow, squadFilter = false)

    /** Nomes expostos dado o catálogo completo. */
    fun visible(all: List<String>, f: Flags): List<String> = all.filter { f.allowMultiAgent || it !in RECURSIVE }

    fun recursiveRefusal(tool: String, worker: Boolean): String? =
        if (worker && tool in RECURSIVE) "RECUSADO: um worker não cria outros workers. Faça a subtarefa você mesmo com as ferramentas disponíveis." else null
}

/** Um limitador por app: todos os workers dividem a mesma cota do provedor. */
object WorkerRate { val shared = AdaptiveConcurrency(5) }


/** Workers cujo contexto estourou e já foi compactado: o loop do worker refaz a chamada em vez de encerrar. */
internal val workerRecompacted: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
