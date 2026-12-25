package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the CLI waits for, in the conversation: a step to allow, a question to answer, or a plan to approve. */
@Composable
fun AskCard(talk: Talk, ask: TalkAsk) {
    val c = LocalArgos.current
    val context = LocalContext.current

    fun say(line: String, always: Boolean = false) = Chats.answer(context, talk, ask, line, always)

    Block(kind = BlockKind.Warn) {
        Text(
            when (ask.kind) {
                TalkAsk.Kind.Command -> stringResource(R.string.ask_command)
                TalkAsk.Kind.Edit -> stringResource(R.string.ask_edit)
                TalkAsk.Kind.Question -> stringResource(R.string.ask_question)
                TalkAsk.Kind.Plan -> stringResource(R.string.ask_plan)
                TalkAsk.Kind.Other -> stringResource(R.string.ask_other, ask.tool)
            },
            color = c.text0,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (ask.kind == TalkAsk.Kind.Command && ask.about.isNotBlank()) {
            Text(ask.about, color = c.text1, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp))
        }
        if (ask.kind == TalkAsk.Kind.Question) {
            Questions(ask, onSend = { say(ask.allow(it)) }, onRefuse = { say(ask.refuse("")) })
            return@Block
        }
        if (ask.detail.isNotBlank()) {
            SelectionContainer(
                Modifier
                    .padding(top = 10.dp)
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .background(c.bg0, ControlShape)
                    .border(1.dp, c.border, ControlShape)
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
            ) {
                if (ask.kind == TalkAsk.Kind.Plan) {
                    MarkdownText(ask.detail)
                } else {
                    Text(ask.detail, color = c.text0, fontSize = 12.5.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton(
                stringResource(if (ask.kind == TalkAsk.Kind.Plan) R.string.ask_keep_planning else R.string.action_refuse),
                Modifier.weight(1f),
            ) { say(ask.refuse("")) }
            PrimaryButton(
                stringResource(if (ask.kind == TalkAsk.Kind.Plan) R.string.ask_approve else R.string.action_allow),
                Modifier.weight(1f), compact = true,
            ) {
                // An approved plan is carried out step by step, each asked for.
                if (ask.kind == TalkAsk.Kind.Plan) Chats.choose(context, talk, talk.choice.copy(mode = TalkMode.Ask))
                say(ask.allow())
            }
        }
        when {
            ask.kind == TalkAsk.Kind.Edit || ask.kind == TalkAsk.Kind.Plan -> GhostButton(
                stringResource(R.string.ask_all_edits),
                Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Chats.choose(context, talk, talk.choice.copy(mode = TalkMode.Edit))
                say(ask.allow(mode = TalkMode.Edit))
            }
            ask.rules.isNotEmpty() -> {
                GhostButton(stringResource(R.string.ask_always), Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    say(ask.allow(), always = true)
                }
                Helper(stringResource(R.string.ask_always_hint, ask.rules.joinToString(", ")), Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** The CLI's questions, each with its options and room for an answer of one's own. */
@Composable
private fun Questions(ask: TalkAsk, onSend: (Map<String, String>) -> Unit, onRefuse: () -> Unit) {
    val c = LocalArgos.current
    val picked = remember(ask.id) { mutableStateMapOf<String, Set<String>>() }
    val written = remember(ask.id) { mutableStateMapOf<String, String>() }

    fun answer(question: TalkAsk.Question): String {
        val own = written[question.text].orEmpty().trim()
        val chosen = question.choices.map { it.label }.filter { it in picked[question.text].orEmpty() }
        return (chosen + own).filter { it.isNotEmpty() }.joinToString(", ")
    }

    ask.questions.forEach { question ->
        Text(question.text, color = c.text0, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        question.choices.forEach { choice ->
            val on = choice.label in picked[question.text].orEmpty()
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .clip(ControlShape)
                    .background(if (on) c.bg3 else c.bg1)
                    .border(1.dp, if (on) c.accent else c.border, ControlShape)
                    .toggleable(value = on, role = if (question.many) Role.Checkbox else Role.RadioButton) {
                        val now = picked[question.text].orEmpty()
                        picked[question.text] = when {
                            on -> now - choice.label
                            question.many -> now + choice.label
                            else -> setOf(choice.label)
                        }
                        // One answer only: an option takes the place of what was written.
                        if (!question.many) written.remove(question.text)
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(choice.label, color = c.text0, fontSize = 14.sp, lineHeight = 19.sp)
                    if (choice.detail.isNotBlank()) Helper(choice.detail, Modifier.padding(top = 2.dp))
                }
                if (on) Icon(Icons.Check, null, tint = c.accent, modifier = Modifier.size(16.dp))
            }
        }
        TextInput(
            written[question.text].orEmpty(),
            {
                written[question.text] = it
                if (!question.many && it.isNotBlank()) picked.remove(question.text)
            },
            stringResource(R.string.ask_own_answer),
            Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GhostButton(stringResource(R.string.action_refuse), Modifier.weight(1f), onClick = onRefuse)
        PrimaryButton(
            stringResource(R.string.action_answer), Modifier.weight(1f), compact = true,
            enabled = ask.questions.all { answer(it).isNotEmpty() },
        ) { onSend(ask.questions.associate { it.text to answer(it) }) }
    }
}

/** How the next messages are answered: how much is done unasked, the model, and its effort. */
@Composable
fun ChoiceBar(talk: Talk, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var sheet by remember { mutableStateOf<String?>(null) }
    val choice = talk.choice
    val auto = stringResource(R.string.talk_auto)
    val codex = talk.account.cli == Cli.CODEX
    val modes = if (codex) {
        listOf(
            Option(TalkMode.Ask.name, stringResource(R.string.mode_read), stringResource(R.string.mode_read_hint)),
            Option(TalkMode.All.name, stringResource(R.string.mode_all), stringResource(R.string.mode_all_hint)),
        )
    } else {
        listOf(
            Option(TalkMode.Ask.name, stringResource(R.string.mode_ask), stringResource(R.string.mode_ask_hint)),
            Option(TalkMode.Edit.name, stringResource(R.string.mode_edit), stringResource(R.string.mode_edit_hint)),
            Option(TalkMode.Plan.name, stringResource(R.string.mode_plan), stringResource(R.string.mode_plan_hint)),
        )
    }
    val efforts = listOf(
        "low" to R.string.effort_low, "medium" to R.string.effort_medium, "high" to R.string.effort_high,
        "xhigh" to R.string.effort_xhigh, "max" to R.string.effort_max,
    ).map { (id, label) -> Option(id, stringResource(label)) }
    val models = TalkChoice.MODELS.map { Option(it, it.replaceFirstChar { letter -> letter.uppercase() }) }

    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SelectTrigger((modes.firstOrNull { it.id == choice.mode.name } ?: modes.first()).label, Modifier.weight(1.2f)) { sheet = "mode" }
        // The names of the others are Claude Code's; Codex goes by its own settings.
        if (!codex) {
            SelectTrigger(
                models.firstOrNull { it.id == choice.model }?.label ?: stringResource(R.string.talk_model),
                Modifier.weight(1f),
            ) { sheet = "model" }
            SelectTrigger(
                efforts.firstOrNull { it.id == choice.effort }?.label ?: stringResource(R.string.talk_effort),
                Modifier.weight(1f),
            ) { sheet = "effort" }
        }
    }

    fun set(next: TalkChoice) {
        Chats.choose(context, talk, next)
        sheet = null
    }
    when (sheet) {
        "mode" -> OptionSheet(stringResource(R.string.talk_mode), modes, choice.mode.name, { sheet = null }) { id ->
            set(choice.copy(mode = TalkMode.valueOf(id)))
        }
        "model" -> OptionSheet(stringResource(R.string.talk_model), listOf(Option("", auto)) + models, choice.model, { sheet = null }) { set(choice.copy(model = it)) }
        "effort" -> OptionSheet(stringResource(R.string.talk_effort), listOf(Option("", auto)) + efforts, choice.effort, { sheet = null }) { set(choice.copy(effort = it)) }
    }
}
