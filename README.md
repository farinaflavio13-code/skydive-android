# SkyDive per Android

Clone funzionale e open source per Android di **SkyDive**, l'interfaccia voce-schermo di OpenAI
per computer: parli o scrivi, l'agente vede cosa c'è sullo schermo, esegue i passaggi e ti risponde,
mentre disegna indicazioni e chiede conferma prima delle azioni sensibili.

Questa app è nativa: **Kotlin + Jetpack Compose + Material 3**, `minSdk 26` (Android 8.0),
`targetSdk 35` (Android 15). Non è affiliata a OpenAI e non usa il servizio ChatGPT: funziona con
una **API Key personale OpenAI o compatibile** (Function Calling / Chat Completions) oppure, in
alternativa, con un **modello decisionale locale** che gira sul telefono senza API Key.

---

## Cos'è OpenAI Skydive (riferimento)

OpenAI ha presentato Skydive il 14 dicembre 2026 come nuova interfaccia della app desktop ChatGPT
per macOS (poi Windows). I punti distintivi dell'originale sono:

- comandi **a voce o testo** e lavoro in tempo reale dentro le app;
- visione continua dello schermo (video live) e ascolto continuo dell'audio;
- **puntatore e overlay** per disegnare, annotare e indicare i controlli;
- possibilità di **interrompere o fermare** subito (`Stop`, doppio `Esc`);
- **conferma** prima di azioni come inviare messaggi o eliminare file;
- controlli di velocità (Deliberate / Balanced / Fast) e modalità di guida.

Questa app riprende questi comportamenti su Android con i mezzi disponibili senza root e senza
server: lettura dell'albero di Accessibilità, azioni reali sul telefono, puntatore e annotazioni
disegnati sopra le app, HUD con Stop, conferme per le azioni sensibili, modalità **Drive** e
**Guida**. Non replica il video/audio live proprietario di OpenAI: il modello riceve una istantanea
testuale della UI prima e dopo ogni azione e risponde a turni vocali.

---

## Funzionalità

### Interfaccia in stile OpenAI Skydive
- **Marchio**: nuvoletta bianca e azzurra con il puntatore blu scuro, disegnata in codice (logo
  dell'app, dashboard, bolla, barra e icona di notifica). Palette bianca e azzurra SkyDive, come
  l'app desktop ChatGPT.
- **Bolla flottante** trascinabile con il marchio SkyDive (nessuna libreria UI esterna):
  - **1 tocco**: avvia l'ascolto; se sta ascoltando lo annulla, se l'agente sta pensando annulla il
    comando, se sta parlando interrompe e riascolta.
  - **doppio tocco**: chiude l'overlay e il servizio.
  - animazioni per ascolto (anello azzurro reattivo al volume del microfono), ragionamento, risposta
    ed errore.
- **Barra SkyDive** in alto al centro, come nell'originale: pillola bianca con il marchio, testo del
  comando o trascrizione in tempo reale, pulsante tondo del microfono (toccalo per parlare o
  fermare l'ascolto), pulsante **Stop** e **✕** per chiudere l'overlay. Conferma inline
  (`Annulla` / `Esegui`) per le azioni sensibili.
- **Puntatore e annotazioni**: cursore blu scuro con bordo bianco, cerchio e freccia azzurri,
  etichette blu notte.
- **Conferma inline** nell'HUD (`Annulla` / `Esegui`, timeout 10 s) per inviare, pagare, acquistare,
  eliminare, chiamare, installare, pubblicare, condividere, confermare e azioni simili.
- **Layer puntatore/annotazioni** trasparente ai tocchi: freccia SkyDive animata, onda al tocco,
  cerchio evidenziatore, freccia ed etichetta (fino a 5 indicazioni).

### Motore di controllo Android (`AccessibilityService`)
- Lettura dell'albero UI visibile: testi, descrizioni, ID, classi, coordinate, flag cliccabile,
  modificabile, scorrevole, focalizzato, disabilitato, selezionato.
- **Campi password**: testo mai letto né scritto; i nodi sono marcati `password` e l'agente rifiuta
  di compilarli.
- Azioni reali:
  - aprire app installate per nome (o pacchetto) tramite `PackageManager`;
  - tocco e pressione lunga per testo o coordinate (`performAction` / `dispatchGesture`);
  - scorrimento su/giù/sinistra/destra sull'area scorrevole più grande;
  - scrittura nel campo focalizzato (`ACTION_SET_TEXT`), con fallback sul primo campo visibile;
  - Indietro, Home, pannello notifiche;
  - torcia on/off (`CameraManager.setTorchMode`), batteria (`BatteryManager`), posizione GPS
    (`LocationManager` + `LocationManagerCompat`).

### Loop agente AI
1. Comando vocale trascritto dal **riconoscimento vocale del telefono** (di solito Google, molto più
   preciso; su Android 13+ usa il riconoscimento on-device quando disponibile) oppure dal modello
   **Vosk locale** (Impostazioni → Riconoscimento vocale → Locale). Il testo parziale appare nella barra.
2. Istantanea JSON della schermata (`AccessibilityService`).
3. Chiamata a `/chat/completions` con Function Calling e tool in base alla modalità.
4. Esecuzione dell'azione, attesa di stabilizzazione, nuova istantanea e verifica del risultato.
5. Nessun limite fisso di passaggi: l'agente continua finché il comando non è completato o non
   arriva la risposta finale (puoi fermarlo in qualsiasi momento con **Stop**). La risposta breve
   viene mostrata nell'HUD e letta con `TextToSpeech`.
6. Salvataggio nella cronologia locale con risposta e registro azioni.

Tool disponibili in **Drive**: `open_app`, `click`, `long_press`, `scroll`, `type_text`,
`press_back`, `press_home`, `open_notifications`, `set_flashlight`, `schedule_task`,
`annotate_screen`, `clear_annotations`, `get_battery`, `get_location`.

### Task programmati
- In **Drive** (motore API) puoi far programmare un comando a Skydive, per esempio «tra 10 minuti
  accendi la torcia» oppure «alle 18:30 apri WhatsApp». L'agente chiama `schedule_task` con il
  comando da eseguire e un'attesa in minuti (`delay_minutes`) o un'ora `HH:MM` (oggi, oppure domani
  se l'ora è già passata).
- Il task viene salvato sul telefono e affidato ad `AlarmManager`; all'orario scelto SkyDive apre
  l'overlay ed esegue il comando come se l'avessi pronunciato (con le stesse conferme per le azioni
  sensibili). Serve che Overlay e Accessibilità restino attivi: se mancano, arriva una notifica.
- I task pendenti sono elencati nella dashboard (**Task programmati**) e si possono annullare con
  l'icona del cestino. Dopo un riavvio del telefono gli allarmi vengono registrati di nuovo.
- Per gli allarmi esatti su Android 12+ SkyDive chiede il permesso `SCHEDULE_EXACT_ALARM`; se non è
  concesso usa un allarme leggermente posticipato (risparmio energetico).

Tool disponibili in **Guida**: `annotate_screen`, `clear_annotations`, `get_battery`,
`get_location`. In Guida l'agente non può toccare, scrivere o aprire app: spiega e disegna.

### Motore locale (senza API Key)
- In Impostazioni si sceglie il motore **API** (OpenAI o compatibile) oppure **Locale**. La API Key
  resta salvata e si può usare in qualsiasi momento.
- Motore locale: **Laya Multilingual** (MediaPipe Decision Maker, mmBERT-base, Apache-2.0) eseguito
  da **MediaPipe Decision Maker** (`com.google.mediapipe:tasks-decision` 1.2.0, CPU) tramite LiteRT.
  Il modello `.task` (circa 679 MB, `laya_s512.task`) viene scaricato al primo comando da Hugging
  Face (`litert-community/MediaPipe-DecisionMaker-Laya`), con download riprendibile. È un modello
  decisionale più pesante del precedente EmbeddingGemma 2.
- Nota: UI-TARS-2B non è disponibile in formato mobile (`.task`/`.litertlm`); è distribuito solo
  come GGUF/safetensors. SkyDive usa quindi il modello decisionale Laya, compatibile con il
  runtime MediaPipe già in uso.
- Il modello non genera testo: sceglie tra opzioni descritte in italiano (intento del comando,
  elemento dello schermo, app installata) con probabilità. SkyDive estrae gli argomenti dal comando
  (nome app, testo da scrivere, direzione di scorrimento) e usa gli stessi canali dell'agente API:
  servizio di Accessibilità, conferme `SafetyPolicy`, log azioni e cronologia.
- Comandi supportati in locale: apri app, tocca, tieni premuto (in Guida indica l'elemento),
  scrivi/cerca, scorri, Indietro, Home, notifiche, torcia on/off, batteria, posizione.
- «Scatta una foto», «scatta la foto», «premi l'otturatore»: in Drive apre la Fotocamera se serve e
  tocca il pulsante di scatto con un vero tocco (prima per descrizione, poi per posizione); in
  Guida indica il pulsante di scatto.
- Apertura app: il nome può essere detto in modo diverso o essere trascritto male dal
  riconoscimento vocale (es. «uotsapp» → WhatsApp, «feisbuc» → Facebook, «iutub» → YouTube,
  «tik tok» → TikTok): SkyDive confronta anche la pronuncia, le descrizioni delle app e, se non
  trova corrispondenze, chiede al modello locale di scegliere tra le app più comuni.
- Le domande libere e i comandi multi-passaggio richiedono il motore API: in Locale SkyDive lo dice
  chiaramente. Una soglia di confidenza e un controllo lessicale evitano azioni sbagliate quando il
  modello è incerto.

### Dashboard e impostazioni
- Dashboard chiara in stile SkyDive: scheda azzurra con il marchio e il pulsante **Avvia / Chiudi
  Skydive**, selettore modalità **Drive / Guida**, stato del motore AI, stato degli accessi con
  pulsanti rapidi (Microfono, Overlay, Accessibilità, Posizione, Notifiche su Android 13+),
  elenco dei **task programmati** annullabili, cronologia espandibile con log azioni.
- Impostazioni: selettore motore **API / Locale**, riconoscimento vocale **Sistema / Locale (Vosk)**,
  API Key (mostrata mascherata), modello con chip
  suggeriti (`gpt-4o-mini`, `gpt-4o`, `gpt-4.1-mini`, `gpt-4.1`) e nome personalizzabile, URL base
  personalizzabile, velocità azioni (Deliberata / Bilanciata / Rapida), note su privacy e
  protezioni.
- API Key salvata con **`EncryptedSharedPreferences`** (AES-256-GCM, chiave master in Android
  Keystore). Backup disabilitato (`allowBackup="false"`).

---

## Compilazione

Requisiti: JDK 17, Android SDK Platform 35 e Build Tools 35.0.0.

```bash
export JAVA_HOME=/percorso/jdk17
export ANDROID_HOME=/percorso/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleDebug
```

APK generato in `app/build/outputs/apk/debug/app-debug.apk`.

Il wrapper Gradle è incluso: `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`,
`gradle/wrapper/gradle-wrapper.properties`.

### GitHub Actions
`.github/workflows/build-apk.yml` compila a ogni push su `main` (o avvio manuale) con JDK 17,
installa platform/build-tools 35 e lancia `./gradlew assembleDebug --stacktrace`. L'APK viene
caricato come artifact **`skydive-debug-apk`**.

---

## Guida rapida

1. Installa l'APK e apri **SkyDive**.
2. Tocca **Configura** e scegli il motore: **API** (inserisci API Key, modello e URL base; default
   `https://api.openai.com/v1`) oppure **Locale** (nessuna API Key: al primo comando scarica il
   modello decisionale, circa 679 MB). Salva.
3. Concedi i tre accessi necessari dalla dashboard:
   - **Microfono**;
   - **Overlay sopra altre app**;
   - **Servizio di Accessibilità** (su Android 13+ con sideload, se l'interruttore è grigio:
     Impostazioni app → ⋮ → *Consenti impostazioni limitate*).
   - Opzionali: **Posizione** (per `get_location`) e **Notifiche** (Android 13+).
4. Scegli **Drive** (agisce) o **Guida** (mostra dove toccare) e tocca **Avvia SkyDive Overlay**.
5. Apri un'app qualsiasi, tocca la bolla (o il microfono nella barra in alto) e parla in italiano.
   Con il riconoscimento Automatico si usa il servizio vocale del telefono; con Locale (Vosk) al
   primo comando SkyDive scarica il modello vocale (circa 47 MB). Con il motore Locale scarica anche
   il modello decisionale (circa 679 MB). Esempi:
   - «Apri WhatsApp», «Tocca Invia», «Scrivi ciao a mamma» (funzionano anche in Locale)
   - «Scatta una foto», «Scorri in basso»
   - «Cerca gatti su Chrome» (in Drive con motore API: apre Chrome, tocca la barra, scrive e cerca)
   - «Mostrami dove si spegne il Wi-Fi» (in Guida: annota il controllo e spiega)
   - «Accendi la torcia», «Quanta batteria ho?», «Dove sono?»
   - «Tra 10 minuti spegni la torcia», «Alle 18:30 apri WhatsApp» (motore API, modalità Drive)
6. Quando SkyDive chiede conferma per un'invio o un'eliminazione, scegli **Annulla** o **Esegui**
   nell'HUD. **Stop** ferma il comando corrente; il doppio tocco sulla bolla chiude l'overlay.

---

## Sicurezza, privacy e limiti

- La API Key resta cifrata sul telefono e viene inviata solo all'endpoint configurato. Non viene
  mai scritta nei log né mostrata nella cronologia.
- Il testo della schermata, i comandi vocali e i risultati dei tool vengono inviati al provider AI
  scelto dall'utente. Nessun server dello sviluppatore, nessuna immagine o registrazione salvata.
- HTTP in chiaro è accettato solo per endpoint locali/compatibili; per i provider pubblici usare
  HTTPS.
- I task programmati restano solo sul telefono (SharedPreferences) e vengono eseguiti in locale
  all'orario scelto; il comando non viene inviato a nessun server se non al provider AI
  configurato nel momento dell'esecuzione.
- I campi password sono esclusi da lettura e scrittura. Le azioni sensibili richiedono conferma
  tramite un controllo nel codice (`SafetyPolicy`), non solo nel prompt.
- La conferma si basa sul testo del controllo quando l'agente usa `click`/`long_press` con `text`;
  un tocco dato solo con coordinate non può essere classificato. Il prompt chiede di indicare
  sempre il testo per i pulsanti sensibili.
- HUD e bolla sono finestre dell'overlay: se un controllo dell'app si trova esattamente sotto di
  esse, il tocco viene ricevuto dall'overlay e non dall'app. In quel caso l'agente se ne accorge
  dalla nuova istantanea e può cambiare schermata o scorrere.
- Riconoscimento vocale **Automatico** (predefinito): usa il servizio vocale del telefono (ad
  esempio Google), molto più preciso del modello locale; l'audio viene trascritto da quel servizio
  secondo le sue regole. Su Android 13+ SkyDive preferisce il riconoscimento on-device quando
  disponibile. Scegliendo **Locale (Vosk)** in Impostazioni l'audio resta sul telefono (nessuna
  rete, nessuna API Key): Vosk usa il modello italiano `vosk-model-small-it-0.22` (Apache 2.0),
  scaricato al primo uso (~47 MB) da alphacephei.com. Il TTS usa la voce del dispositivo.
- Con il motore **Locale** il comando, l'istantanea della schermata e il modello restano sul
  telefono: nessun dato viene inviato a un provider AI. La connessione serve solo per scaricare una
  volta i modelli (Vosk e EmbeddingGemma 2 da Hugging Face).
- Non è un port del protocollo Skydive di OpenAI: niente video/audio live, niente login ChatGPT,
  niente sessioni cloud. La lettura della UI è testuale; app con canvas/WebGL senza nodi accessibili
  possono essere lette solo in parte.
- Alcuni produttori (Xiaomi, Samsung, Huawei, ecc.) limitano overlay e servizi in background:
  concedere avvio automatico e batteria senza restrizioni se la bolla scompare.

---

## Struttura del progetto

```text
app/src/main/java/com/skydive/assistant/
├── SkyDiveApp.kt                 Application + contenitore dipendenze
├── data/
│   ├── SecureSettings.kt         API Key/modello/URL in EncryptedSharedPreferences
│   ├── AppPreferences.kt         Modalità Drive/Guida, velocità azioni e motore API/Locale
│   ├── ScheduledTaskStore.kt     Task programmati salvati sul telefono
│   └── HistoryRepository.kt      Cronologia comandi e log azioni (JSON locale)
├── schedule/
│   ├── ScheduledTaskScheduler.kt Allarmi AlarmManager per i task programmati
│   ├── ScheduledTaskReceiver.kt  Avvia il task all'orario scelto
│   └── BootReceiver.kt           Ripristina gli allarmi dopo un riavvio
├── accessibility/
│   ├── UiSnapshot.kt             Modello e JSON dell'istantanea UI
│   └── SkyDiveAccessibilityService.kt  Lettura schermo, matching, gesture, azioni
├── control/
│   ├── ToolResult.kt
│   └── DeviceController.kt       Torcia, batteria, posizione GPS
├── voice/
│   ├── VoiceEngine.kt            Interfaccia comune dei riconoscitori vocali
│   ├── SystemVoiceEngine.kt      Riconoscimento del telefono (Google / on-device)
│   └── LocalVoiceEngine.kt       Riconoscimento vocale locale (Vosk): download modello, microfono
├── decision/
│   ├── LocalDecisionEngine.kt    Modello decisionale locale (MediaPipe Decision Maker + EmbeddingGemma 2)
│   ├── LocalDecisionQuestions.kt Domande (intento, elemento, app) e soglie di confidenza
│   └── LocalAgentRunner.kt       Esecuzione locale dei comandi senza API Key
├── agent/
│   ├── AgentModels.kt
│   ├── ToolDefinitions.kt        Schema tool, prompt Drive/Guida, SafetyPolicy
│   ├── OpenAiClient.kt           Client Chat Completions + Function Calling
│   └── SkyDiveAgent.kt           Loop agente, verifica, log, cronologia
├── overlay/
│   ├── OverlayEffects.kt         Ponte agente ↔ overlay
│   ├── MicBubbleView.kt          Bolla flottante trascinabile
│   ├── HudView.kt                HUD, Stop, conferma inline
│   ├── GuideOverlayView.kt       Puntatore, onde, annotazioni
│   └── FloatingMicService.kt     Foreground service, voce, TTS, overlay
└── ui/
    ├── MainActivity.kt, MainViewModel.kt
    ├── DashboardScreen.kt, SettingsScreen.kt, Components.kt
    └── theme/Theme.kt
```

---

## Riferimenti e progetti open source consultati

- OpenAI — [Meet Skydive](https://openai.com/index/meet-skydive/) e
  [Using Skydive on Mac and Windows](https://help.openai.com/en/articles/20001745-using-skydive-on-mac-and-windows)
- [fundotinc/joyride](https://github.com/fundotinc/joyride) — prototipo Android di Skydive (MIT)
- [kwd11/quadro](https://github.com/kwd11/quadro) — agente vocale Android con bolla e puntatore (MIT)
- [dimivelev/droiddive-android](https://github.com/dimivelev/droiddive-android) — agente live con overlay e ink (Apache-2.0)
- [junaidaliruk/skim](https://github.com/junaidaliruk/skim) — alternativa leggera con guida sullo schermo
- [ikykalok/SkyDive-App](https://github.com/ikykalok/SkyDive-App) — app Android SkyDive con HUD e modalità Drive/Guida
- [droidrun/mobilerun-portal](https://github.com/droidrun/mobilerun-portal) — servizio Accessibilità e overlay
- [alphacep/vosk-api](https://github.com/alphacep/vosk-api) — riconoscimento vocale offline (Apache-2.0);
  modello italiano `vosk-model-small-it-0.22` di Alpha Cephei
- [MediaPipe Decision Maker](https://developers.google.com/edge/mediapipe/solutions/decision/decision_maker)
  — `com.google.mediapipe:tasks-decision` (Apache-2.0), esecuzione di modelli decisionali on-device
- [Laya Multilingual per MediaPipe Decision Maker](https://huggingface.co/litert-community/MediaPipe-DecisionMaker-Laya)
  — modello decisionale locale di Google (EmbeddingGemma, Apache-2.0)

Nessun codice di questi progetti è stato copiato: l'implementazione è originale e indipendente.
SkyDive, ChatGPT e OpenAI sono marchi dei rispettivi proprietari.
