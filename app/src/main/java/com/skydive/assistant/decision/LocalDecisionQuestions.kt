package com.skydive.assistant.decision

import com.google.mediapipe.tasks.decision.ChoiceQuestion
import com.google.mediapipe.tasks.decision.ScoringMode

/**
 * Questions asked to the local decision model. EmbeddingGemma 2 maps the whole question (command
 * plus option descriptions) into embeddings, so rich Italian descriptions and concrete examples
 * per option give the best results. Options are normalized with a uniform prior because they are
 * heterogeneous and depend on the current screen or on the installed apps.
 */
object LocalDecisionQuestions {
    /** Below this confidence the intent answer is checked again against simple Italian keywords. */
    const val INTENT_MIN_CONFIDENCE = 0.45f
    /** Below this confidence the candidate chosen by the model for an element is not trusted. */
    const val ELEMENT_MIN_CONFIDENCE = 0.10f
    /** Below this confidence the app shortlist keeps its lexical order instead of the model choice. */
    const val APP_MIN_CONFIDENCE = 0.15f
    /** Confidence requested when the model chooses among all apps without any lexical match. */
    const val APP_FALLBACK_CONFIDENCE = 0.35f

    private const val INTENT_INSTRUCTIONS =
        "Classifica il comando vocale dell'utente in italiano scegliendo l'azione richiesta."

    private val INTENT_CRITERIA: Map<String, String> = linkedMapOf(
        "apri_app" to "Aprire o avviare un'app installata sul telefono: «apri WhatsApp», «avvia Chrome», «lancia la fotocamera», «apri Spotify».",
        "tocca" to "Toccare, premere o cliccare un elemento sullo schermo come un pulsante, un link o una voce: «tocca Invia», «premi OK», «clicca sulla foto», «scatta la foto», «premi il pulsante Accetta».",
        "scorri" to "Scorrere la pagina o l'elenco in una direzione: «scorri in giù», «vai più in basso», «scorri verso sinistra», «scorri in su».",
        "scrivi" to "Scrivere o digitare un testo in un campo di testo, come un messaggio, una ricerca o una nota: «scrivi ciao a mamma», «cerca il meteo», «digita la password».",
        "indietro" to "Tornare alla schermata precedente: «torna indietro», «torna alla schermata prima», «vai indietro».",
        "home" to "Tornare alla schermata principale del telefono: «vai alla home», «torna alla schermata iniziale».",
        "notifiche" to "Aprire il pannello delle notifiche: «mostra le notifiche», «apri la tendina delle notifiche».",
        "torcia_on" to "Accendere la torcia o il flash: «accendi la torcia», «accendi il flash».",
        "torcia_off" to "Spegnere la torcia o il flash: «spegni la torcia», «spegni il flash».",
        "batteria" to "Chiedere il livello della batteria o se il telefono è in carica: «quanta batteria mi resta?», «il telefono è in carica?».",
        "posizione" to "Chiedere la posizione o il luogo in cui si trova l'utente: «dove mi trovo?», «che posizione sono?».",
        "rispondi" to "Una domanda generica, una chiacchiera o una richiesta di testo libero che non è un'azione sul telefono: «che tempo fa?», «chi ha vinto?», «raccontami una barzelletta», «scrivimi una poesia»."
    )

    fun intentQuestion(): ChoiceQuestion = ChoiceQuestion.withDescriptions(
        LinkedHashMap(INTENT_CRITERIA),
        0f,
        INTENT_INSTRUCTIONS,
        ScoringMode.LENGTH_NORMALIZED_LOG_PROB,
        true
    )

    fun elementQuestion(criteria: Map<String, String>, longPress: Boolean): ChoiceQuestion = ChoiceQuestion.withDescriptions(
        criteria,
        0f,
        if (longPress) {
            "Scegli l'elemento dello schermo che l'utente vuole tenere premuto a lungo in base al comando vocale."
        } else {
            "Scegli l'elemento dello schermo che l'utente vuole toccare in base al comando vocale."
        },
        ScoringMode.LENGTH_NORMALIZED_LOG_PROB,
        true
    )

    fun appQuestion(criteria: Map<String, String>): ChoiceQuestion = ChoiceQuestion.withDescriptions(
        criteria,
        0f,
        "Scegli l'app installata che l'utente vuole aprire in base al comando vocale.",
        ScoringMode.LENGTH_NORMALIZED_LOG_PROB,
        true
    )
}
