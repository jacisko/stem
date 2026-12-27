package sk.awantech.stem.ui.mdx

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.mdx.ReplyNodes
import sk.awantech.stem.core.mdx.activeForm
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.ui.chat.barForms
import sk.awantech.stem.ui.chat.formsInChat
import sk.awantech.stem.ui.theme.StemTheme

/**
 * Every MDX sample drawn as a reply, for checking the components by eye in light and dark. Opened
 * from Settings in debug builds, or with
 * `adb shell am start -n <applicationId>/sk.awantech.stem.ui.mdx.MdxGalleryActivity`: the extra
 * `--es mdxOnly <name>` shows one sample and `--ez mdxStream true` types it out the way a streaming
 * reply arrives. Interactive components only log what they would send.
 */
class MdxGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val only = intent.getStringExtra("mdxOnly")
        val stream = intent.getBooleanExtra("mdxStream", false)
        // The chat's own root: the surface sets the text colour for light and dark.
        setContent {
            StemTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MdxGallery(only, stream) }
            }
        }
    }
}

private const val THREAD = "gallery"

@Composable
private fun MdxGallery(only: String?, stream: Boolean) {
    val shown = samples.filter { only == null || it.first == only }
    // Characters shown so far while typing one sample out; null shows every sample whole.
    var typed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(stream, only) {
        val sample = shown.singleOrNull()?.second
        if (!stream || only == null || sample == null) return@LaunchedEffect
        for (i in 0..sample.length) {
            typed = i
            delay(40)
        }
    }
    var lastSubmit by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val drafts = remember { LiveFormDrafts(MemoryFormDrafts(), scope) }
    val messages = shown.map { (name, text) ->
        ChatMessage("gallery:$name", "assistant", typed?.let { text.take(it) } ?: text)
    }
    val nodes = messages.associate { it.id to ReplyNodes.of(it.content) }
    val send: (String) -> String? = { text ->
        Log.i("MdxGallery", "submit ${text.length} chars")
        lastSubmit = text
        "gallery-send"
    }
    var shownForms by remember { mutableStateOf(emptySet<String>()) }
    val forms = barForms(formsInChat(THREAD, messages) { nodes.getValue(it.id) }, shownForms).map { it.form }
    val active = activeForm(forms, drafts::load)

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Text("MDX gallery", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(14.dp))
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            items(messages, key = { it.id }) { message ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        message.id.removePrefix("gallery:"),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val context = ReplyContext(
                        threadId = THREAD,
                        isLatest = true,
                        busy = false,
                        onSend = send,
                        formDrafts = drafts,
                        messageKey = message.id,
                        onAsk = { lastSubmit = "About “$it”: " },
                        onFormShown = { if (it !in shownForms) shownForms = shownForms + it },
                    )
                    ReplyView(nodes.getValue(message.id), context)
                }
            }
            lastSubmit?.let { text ->
                item(key = "submit") {
                    Text(
                        "Would send:\n$text",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        MdxAnswerBar(active, drafts, busy = false, onSend = send, onReveal = {})
    }
}

/** Gallery answers last as long as the screen. */
private class MemoryFormDrafts : FormDraftStore {
    private val drafts = mutableMapOf<String, FormDraft>()
    override var generation = 0
        private set

    override fun load(key: String): FormDraft? = drafts[key]

    override fun save(key: String, draft: FormDraft) {
        if (key.isNotEmpty()) drafts[key] = draft
    }

    override fun clear() {
        drafts.clear()
        generation++
    }
}

/** The iPhone gallery's samples (ios/Stem/Markdown/MdxGallery.swift), as written there. */
private val samples: List<Pair<String, String>> = listOf(
        "callout" to """
Before you wipe the disk, read this.

<Callout type="warn">
This **erases everything** on the drive.

- Back up first
- Double-check the device name
</Callout>

<Callout type="success">
Backups finished at 03:00.
</Callout>

<Callout type="danger">
The key in `config.json` is exposed. Rotate it now.
</Callout>

<Callout>
A callout with no type is an info note.
</Callout>

That's all.
""".trim('\n'),
        "chart-line" to """
Power dominates the bill and dips in spring.

<Chart type="line" title="Monthly bills" unit="€">
```json
[{"month":"Jan","power":92,"water":31},{"month":"Feb","power":88,"water":29},{"month":"Mar","power":75,"water":30},{"month":"Apr","power":61,"water":28}]
```
</Chart>

<Chart type="donut" title="Where it went">
```json
[{"label":"Rent","value":900},{"label":"Food","value":420},{"label":"Transport","value":120},{"label":"Fun","value":80},{"label":"Gifts","value":40},{"label":"Books","value":30},{"label":"Other stuff","value":20}]
```
</Chart>

<Chart type="bar" title="Visitors by country">
```json
{"columns":["Country","2025","2026"],"rows":[["SK",120,180],["CZ",90,140],["AT",40,52]]}
```
</Chart>
""".trim('\n'),
        "code-and-unknown" to """
To draw a chart, write this:

````mdx
<Chart type="line" title="Not a chart">
```json
[{"x":"a","y":1}]
```
</Chart>
````

An unknown tag keeps its content:

<Aside>
This is **still shown**, just without the box.
</Aside>

| Name | Value |
| --- | --- |
| a | 1 |
""".trim('\n'),
        "collapsible" to """
The short answer is yes.

<Collapsible title="Why it works">
The cache keys on the **content hash**, so a renamed file still hits.

> A quote inside, too.
</Collapsible>
""".trim('\n'),
        "compare" to """
<Compare recommend="SQLite">
```json
[{"name":"SQLite","summary":"A file, zero ops","pros":["Nothing to run","Fast reads"],"cons":["One writer"]},{"name":"Postgres","summary":"A real server","pros":["Many writers"],"cons":["Something to run","Backups"]}]
```
</Compare>

SQLite wins because you have one writer.
""".trim('\n'),
        "datatable-wrap" to """
<DataTable caption="Témy šité na joinit">
```json
[{"Téma":"Agent má root. Kto má problém?","Čo rozobrať":"Sandboxy, oprávnenia, prompt injection a čo sa stane po meste, keď agent zmaže produkciu."},{"Téma":"Pamäť AI je databáza, nie kúzlo","Čo rozobrať":"Čo ukladať, ako riešiť zabúdanie a dôvodu, prečo embedding nie je pamäť."},{"Téma":"GPU čaká na pamäť","Čo rozobrať":"Bandwidth, KV cache a prečo lokálne modely brzdí pamäť."}]
```
</DataTable>
""".trim('\n'),
        "datatable-diagram" to """
<DataTable caption="Largest countries">
```json
[{"Country":"Russia","Area (km²)":17098246},{"Country":"Canada","Area (km²)":9984670},{"Country":"China","Area (km²)":9596961}]
```
</DataTable>

<Diagram title="Order flow">
```mermaid
flowchart LR
  App --> Gateway --> Orders --> DB[(Postgres)]
```
</Diagram>
""".trim('\n'),
        // Not a fixture: a diagram long enough to watch grow under `--ez mdxStream true`.
        "diagram-stream" to """
<Diagram title="Sign-in">
```mermaid
sequenceDiagram
  participant P as Phone
  participant S as Stem server
  participant R as Relay
  P->>S: Pair with code
  S-->>P: Device token
  P->>S: Open chat
  S->>R: Push subscription
  R-->>P: Notification
```
</Diagram>
""".trim('\n'),
        "form" to """
I need a couple of things before planning.

<Form prompt="A few details first" submitLabel="Plan my trip">
<Field name="dates" label="Travel dates" placeholder="e.g. 3–10 May" />
<Field name="budget" label="Budget (€)" type="number" />
<Field name="notes" label="Anything else?" type="textarea" />
</Form>
""".trim('\n'),
        "form-choice" to """
I read all 733 facts learned from your chats.

<FactChange check="c-1" change="c1" fact="2833" label="Retired" kind="retire" text="The user works as a cloud engineer for VPC." reason="From a course intro in your Documents folder." status="applied" />

<Form prompt="Answers to the memory check" submitLabel="Send answers">
<Field type="choice" name="q1" label="How is Súmračná 30 connected to you?" hint="From a chat you pasted." other="true">
<Option>Ivka's parents' flat</Option>
<Option>I live there</Option>
</Field>
<Field type="choice" name="q2" label="Which projects are still active?" multiple="true">
<Option>Join</Option>
<Option>joinvc</Option>
</Field>
</Form>
""".trim('\n'),
        "nested" to """
Press <Kbd>Cmd</Kbd> and K to search.

<Tabs>
<Tab label="Usage">
<Callout type="info">
Numbers are from **last week**.
</Callout>

<Chart type="stacked" title="Requests" unit="k">
```json
[{"day":"Mon","web":12,"api":30},{"day":"Tue","web":"14","api":"28"}]
```
</Chart>
</Tab>
<Tab label="Raw">
<Collapsible title="Scatter">
<Chart type="scatter" title="Size vs time">
```json
[{"size":1,"ms":12},{"size":2,"ms":19},{"size":4,"ms":41}]
```
</Chart>
</Collapsible>
</Tab>
</Tabs>
""".trim('\n'),
        "quiz" to """
Let's see what stuck.

<Quiz topic="Capitals">
<Question prompt="Capital of Peru?" answer="Lima">
<Choice>Lima</Choice>
<Choice>Quito</Choice>
<Choice>Bogotá</Choice>
</Question>
<Question prompt="Capital of Slovakia?" answer="Bratislava">
<Choice>Košice</Choice>
<Choice>Bratislava</Choice>
</Question>
</Quiz>
""".trim('\n'),
        "replies" to """
Your spending is mostly rent and food.

<Replies>
<Reply>Compare with last year</Reply>
<Reply>Where can I cut back?</Reply>
<Reply>Show it by week</Reply>
</Replies>
""".trim('\n'),
        "stats" to """
<Stats>
```json
[{"label":"Revenue","value":8200,"previous":8900,"unit":"${'$'}","trend":[7,8,9,8.2]},{"label":"Churn","value":3.1,"previous":3.8,"unit":"%","good":"down"},{"label":"Uptime","value":"99.98%","delta":"+0.02 pp"},{"label":"Tickets","value":42,"previous":42,"good":"neither"}]
```
</Stats>

Revenue slipped, churn improved.
""".trim('\n'),
        "steps-block" to """
<Steps>
<Step>

**Open Settings.** Then pick *Server*.

</Step>
<Step>

**Copy the code.**

```bash
stem pair --show
```

</Step>
</Steps>
""".trim('\n'),
        "steps" to """
Here is how to set it up:

<Steps>
<Step>**Install.** Run `brew install stem`.</Step>
<Step>**Pair.** Scan the code on the desktop.</Step>
<Step>**Chat.** Ask anything.</Step>
</Steps>

Done in three steps.
""".trim('\n'),
        "tabs" to """
Install it for your platform.

<Tabs>
<Tab label="macOS">
1. Download the dmg
2. Drag Stem to Applications

Then open it.
</Tab>
<Tab label="Linux">
- Install the deb:

```bash
sudo apt install ./stem.deb
```
</Tab>
</Tabs>
""".trim('\n'),
)
