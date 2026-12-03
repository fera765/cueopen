package dev.fluwy.app.agent.selfimprove

import dev.fluwy.app.agent.ActionGate
import dev.fluwy.app.agent.AgentRunner
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.GeneralAgent
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Schema de self_improve (só para o agente geral, com a autoevolução ligada). */
internal object SelfImproveSchema {
    fun tool(): JsonObject = dev.fluwy.app.llm.tool("self_improve", Prompts.render("self.tool"), buildJsonObject {
        put("goal", dev.fluwy.app.llm.str("Melhoria e motivo")); put("evidence", dev.fluwy.app.llm.str("Métricas/lições/falhas"))
    }, listOf("goal", "evidence"))

    fun available(ctx: android.content.Context, agentId: String?): Boolean =
        (agentId == null || agentId == GeneralAgent.ID) && SelfImproveStore(ctx).let { it.enabled && it.owner.isNotBlank() && it.repo.isNotBlank() }
}

/**
 * self_improve {goal, evidence}: 1ª chamada clona/atualiza o repo e cria a branch fluwy-self/<data>-<slug>; o agente edita;
 * 2ª chamada confere o diff (allowlist/denylist), roda testes quando há JDK+SDK, faz commit e mostra o cartão
 * "Proposta de melhoria"; só depois da aprovação explícita faz push da branch e abre o PR. Nunca merge, nunca main.
 */
internal suspend fun AgentRunner.selfImproveTool(sessionId: String, goal: String, evidence: String): AgentRunner.ToolResult {
    val cfg = SelfImproveStore(ctx)
    val token = cfg.token()
    val agentId = store.session(sessionId)?.agentId
    if (!SelfImproveSchema.available(ctx, agentId) || token == null || !SelfImprovePolicy.validRepo(cfg.owner, cfg.repo))
        return AgentRunner.ToolResult(Prompts.render("self.off"), isError = true)
    val git = SelfImproveGit(sandbox, sessionId, cfg.owner, cfg.repo, token)
    fun err(m: String) = AgentRunner.ToolResult(Prompts.render("self.done", mapOf("msg" to "ERRO: " + m.take(400))), isError = true)
    return try {
        cfg.openPr()?.let { open ->
            if (git.prOpen(open.prNumber)) return AgentRunner.ToolResult(Prompts.render("self.done", mapOf("msg" to "ERRO: já há PR aberto (${open.prUrl}); aguarde.")), isError = true)
            cfg.upsert(open.copy(state = SelfImproveStore.STATE_CLOSED))
        }
        val base = git.defaultBranch()
        val cur = git.sh("git rev-parse --abbrev-ref HEAD 2>/dev/null").text.trim()
        if (!cur.startsWith(SelfImprovePolicy.BRANCH_PREFIX)) {
            val branch = SelfImprovePolicy.branch(goal, System.currentTimeMillis())
            val prep = git.sh(
                "command -v git >/dev/null || apk add --no-cache git >/dev/null; " +
                    "if [ -d ${git.guestDir}/.git ]; then cd ${git.guestDir} && git remote set-url origin ${git.remoteUrl()} && git fetch --depth 50 origin $base && git checkout -f -B $branch origin/$base && git clean -fdq; " +
                    "else rm -rf ${git.guestDir} && git clone --depth 50 --branch $base ${git.remoteUrl()} ${git.guestDir} && cd ${git.guestDir} && git checkout -b $branch; fi",
                auth = true, cwd = "/root/workspace", timeoutSec = 900)
            if (prep.code != 0) return err("clone/atualização falhou: " + prep.text.takeLast(300))
            cfg.upsert(SelfImproveStore.Record(System.currentTimeMillis(), goal.take(200), branch, "em edição"))
            return AgentRunner.ToolResult(Prompts.render("self.ready", mapOf("dir" to git.guestDir, "branch" to branch, "base" to base)))
        }
        val branch = cur
        if (!SelfImprovePolicy.safePushBranch(branch, base)) return err("branch inválida")
        // Conferência pelo diff ANTES do commit (inclui arquivos novos) e de novo no diff final.
        git.sh("git add -A")
        val pending = git.sh("git diff --cached --name-status").text
        if (pending.isNotBlank()) {
            val v = SelfImprovePolicy.check(pending)
            if (!v.ok) {
                cfg.upsert(SelfImproveStore.Record(System.currentTimeMillis(), goal.take(200), branch, SelfImproveStore.STATE_REFUSED))
                return AgentRunner.ToolResult(Prompts.render("self.refused", mapOf("paths" to v.denied.take(10).joinToString())), isError = true)
            }
            git.sh("git -c user.name='Fluwy' -c user.email='fluwy-self@users.noreply.github.com' commit -qm " + shQuote("feat(agente): ${goal.take(60)}"))
        }
        val names = git.sh("git diff --name-status origin/$base...HEAD").text
        if (names.isBlank()) return AgentRunner.ToolResult(Prompts.render("self.done", mapOf("msg" to "Sem mudanças em relação a $base.")))
        val verdict = SelfImprovePolicy.check(names)
        if (!verdict.ok) return AgentRunner.ToolResult(Prompts.render("self.refused", mapOf("paths" to verdict.denied.take(10).joinToString())), isError = true)
        val head = git.sh("git rev-parse HEAD").text.trim().take(40)
        val stat = git.sh("git diff --stat origin/$base...HEAD").text.trim()
        val key = "self_improve|$branch|$head"
        val sess = store.session(sessionId)
        val now = System.currentTimeMillis()
        val approvals = sess?.items?.filterIsInstance<ChatItem.Approval>().orEmpty()
        val decision = SelfImprovePolicy.decide(approvals.map { Triple(it.callKey, it.state, it.time) }, key, now, ActionGate.DECISION_TTL_MS)
        if (decision == SelfImprovePolicy.Decision.DENIED) {
            cfg.upsert(SelfImproveStore.Record(now, goal.take(200), branch, SelfImproveStore.STATE_DENIED))
            return AgentRunner.ToolResult(Prompts.render("self.done", mapOf("msg" to "NEGADO pelo usuário. Não insista.")), isError = true)
        }
        if (decision != SelfImprovePolicy.Decision.APPROVED) {
            if (decision == SelfImprovePolicy.Decision.ASK) {
                val diff = git.sh("git diff origin/$base...HEAD").text.take(6000)
                store.addItem(sessionId, ChatItem.Assistant(text = SelfImproveCard.markdown(goal, evidence, branch, stat, diff)))
                val ap = ChatItem.Approval(tool = "self_improve", callKey = key, category = ActionGate.Category.SEND.id,
                    summary = "Abrir Pull Request \"${goal.take(80)}\" em ${cfg.owner}/${cfg.repo} (branch $branch)")
                store.addItem(sessionId, ap)
                cfg.upsert(SelfImproveStore.Record(now, goal.take(200), branch, SelfImproveStore.STATE_PROPOSED, files = names.lines().count { it.isNotBlank() }))
                dev.fluwy.app.notify.NotificationCenter.post("Proposta de melhoria", ap.summary, dev.fluwy.app.notify.NotificationCenter.Priority.HIGH,
                    dev.fluwy.app.notify.NotificationCenter.Category.APPROVAL, sessionId, dedupeKey = "approval|$sessionId|$key", focus = ap.id)
            }
            return AgentRunner.ToolResult(Prompts.render("self.wait"), SessionStatus.WAITING_USER)
        }
        val approved = approvals.last { it.callKey == key && it.state == "approved" }
        store.replaceItem(sessionId, approved.copy(state = "used"))
        val tests = SelfImproveCard.runTests(git)
        val push = git.sh("git push origin HEAD:refs/heads/$branch", auth = true, timeoutSec = 300)
        if (push.code != 0) return err("push falhou: " + push.text.takeLast(300))
        val (num, url) = git.openPr(branch, base, "Fluwy: ${goal.take(80)}", SelfImprovePolicy.prBody(goal, evidence, stat, tests))
        cfg.upsert(SelfImproveStore.Record(System.currentTimeMillis(), goal.take(200), branch, SelfImproveStore.STATE_OPEN, url, num, names.lines().count { it.isNotBlank() }))
        store.addItem(sessionId, ChatItem.Assistant(text = "**Proposta de melhoria** — PR aberto: $url"))
        AgentRunner.ToolResult(Prompts.render("self.done", mapOf("msg" to "PR aberto: $url. O merge é do usuário.")))
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        runCatching { dev.fluwy.app.diag.ErrorLog.log("self_improve", "Autoevolução falhou: ${t.message?.replace(token, "***")}", sessionId) }
        err(t.message?.replace(token, "***") ?: t.javaClass.simpleName)
    }
}

internal fun shQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

/** Cartão "Proposta de melhoria" e testes locais. */
internal object SelfImproveCard {
    fun markdown(goal: String, evidence: String, branch: String, stat: String, diff: String) = buildString {
        appendLine("**Proposta de melhoria**"); appendLine()
        appendLine("Motivo: ${goal.take(400)}"); appendLine("Evidência: ${evidence.take(600)}"); appendLine("Branch: `$branch`"); appendLine()
        appendLine("```"); appendLine(stat.take(1500)); appendLine("```")
        appendLine("```diff"); appendLine(diff.replace("```", "ˋˋˋ")); appendLine("```")
        append("Aprove abaixo para abrir o Pull Request. O merge continua sendo seu.")
    }

    /** Testes JVM locais só quando o Linux do app tem JDK e Android SDK; senão, o CI do PR valida. */
    suspend fun runTests(git: SelfImproveGit): String {
        val has = git.sh("command -v java >/dev/null && [ -n \"\$ANDROID_HOME\" ] && [ -x ./gradlew ] && echo yes").text.trim()
        if (has != "yes") return "Não executados no aparelho (sem JDK/Android SDK no Linux do app); o CI do PR valida."
        val r = git.sh("./gradlew testDebugUnitTest --offline -q 2>&1 | tail -20", timeoutSec = 1800)
        return (if (r.code == 0) "testDebugUnitTest local: ok\n" else "testDebugUnitTest local: falhou\n") + r.text.takeLast(800)
    }
}
