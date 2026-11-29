package com.jurisgames.graba.ui

import java.util.Locale

/**
 * The app's words in the device's language: English, or Spanish (Latin American, "vos", like Papeles) when the
 * device is set to Spanish. Each English text is its own key; anything not in [ES] stays English. Placeholders are
 * `{name}`. The choice is made once at start; `-Dgr.lang=es|en` overrides it (tests).
 */
object Lang {
    @Volatile var spanish: Boolean = pick()

    fun pick(): Boolean = (System.getProperty("gr.lang")?.takeIf { it.isNotEmpty() } ?: Locale.getDefault().language) == "es"
}

fun tr(en: String): String = if (Lang.spanish) ES[en] ?: en else en

/** A count in words that read right at 1 (APP-RULES 217): "1 word", "{n} words". */
fun plural(n: Int, one: String, many: String): String = if (n == 1) tr(one) else tr(many, "n" to n)

fun tr(en: String, vararg args: Pair<String, Any?>): String {
    var s = tr(en)
    for ((k, v) in args) s = s.replace("{$k}", v.toString())
    return s
}

/** "60 MB", "350 KB", "1.4 GB": decimal, as phones' storage settings and the download site count. */
fun sizeLabel(bytes: Long): String {
    val loc = if (Lang.spanish) Locale.forLanguageTag("es-419") else Locale.ENGLISH
    return when {
        bytes >= 1_000_000_000L -> String.format(loc, "%.1f GB", bytes / 1e9)
        bytes >= 1_000_000 -> String.format(loc, "%.0f MB", bytes / 1e6)
        else -> "${(bytes + 999) / 1000} KB"
    }
}

val ES: Map<String, String> = mapOf(
    "Graba" to "Graba",
    "Record" to "Grabar",
    "Bring in a sound file" to "Traer un archivo de sonido",
    "Bringing in {name}…" to "Trayendo {name}…",
    "{name} has no sound Graba can read." to "{name} no tiene sonido que Graba pueda leer.",
    "Record a class, a meeting or a voice note. Graba writes down what was said, here on your device." to
        "Grabá una clase, una reunión o una nota de voz. Graba escribe lo que se dijo, acá en tu dispositivo.",
    "Nothing is sent anywhere: no account, no internet needed after the speech model is on your device." to
        "No se envía nada a ningún lado: sin cuenta y sin internet una vez que el modelo de voz está en tu dispositivo.",
    "Recording" to "Grabando",
    "Recording paused" to "Grabación en pausa",
    "Recording {date}" to "Grabación {date}",
    "Recording {time}: tap to see it" to "Grabando {time}: tocá para verla",
    "Paused at {time}: tap to go on" to "En pausa en {time}: tocá para seguir",
    "Paused" to "En pausa",
    "Pause" to "Pausar",
    "Go on" to "Seguir",
    "Mark" to "Marcar",
    "last at {time}" to "la última en {time}",
    "1 mark" to "1 marca", "{n} marks" to "{n} marcas",
    "Stop and keep" to "Terminar y guardar",
    "Sound level" to "Nivel de sonido",
    "You can lock the screen or use other apps: Graba keeps recording." to
        "Podés bloquear la pantalla o usar otras apps: Graba sigue grabando.",
    "The microphone didn't open" to "El micrófono no se abrió",
    "Graba isn't allowed to use the microphone. Allow it in the system settings for Graba, then try again." to
        "Graba no tiene permiso para usar el micrófono. Permitilo en los ajustes del sistema para Graba y probá de nuevo.",
    "Another app is using the microphone (a call or another recorder). Close it and try again." to
        "Otra app está usando el micrófono (una llamada u otra grabadora). Cerrala y probá de nuevo.",
    "This device has no microphone Graba can use. Plug one in, or bring in a sound file instead." to
        "Este dispositivo no tiene un micrófono que Graba pueda usar. Conectá uno, o traé un archivo de sonido.",
    "This device is almost full: free some space to record." to "Este dispositivo está casi lleno: liberá espacio para grabar.",
    "OK" to "Aceptar",
    "Open" to "Abrir",
    "Back" to "Volver",
    "More" to "Más",
    "Search" to "Buscar",
    "Settings" to "Ajustes",
    "Cancel" to "Cancelar",
    "Save" to "Guardar",
    "Remove" to "Quitar",
    "Delete" to "Borrar",
    "Undo" to "Deshacer",
    "Rename" to "Cambiar el nombre",
    "Copied" to "Copiado",
    "Copied. Paste it with Ctrl+V into an email, a chat or a folder." to "Copiado. Pegalo con Ctrl+V en un mail, un chat o una carpeta.",
    "Saved: {name}" to "Guardado: {name}",
    "These have no sound Graba can read: {names}" to "Estos no tienen sonido que Graba pueda leer: {names}",
    "Share" to "Compartir",
    "Recording and getting words" to "Grabar y sacar palabras",
    "Graba is working" to "Graba está trabajando",
    "Deleted: {title}" to "Borrada: {title}",
    "No words yet" to "Todavía sin palabras",
    "No speech heard" to "No se oyó a nadie hablar",
    "No speech was heard in this recording." to "En esta grabación no se oyó a nadie hablar.",
    "Words up to {time}" to "Palabras hasta {time}",
    "1 word" to "1 palabra", "{n} words" to "{n} palabras",
    "Waiting for its turn to get the words" to "Esperando su turno para sacar las palabras",
    "Getting the words… {p}%" to "Sacando las palabras… {p}%",
    "Getting the words: {title}" to "Sacando las palabras: {title}",
    "about a minute left" to "falta alrededor de un minuto",
    "about {n} minutes left" to "faltan alrededor de {n} minutos",
    "You can leave the app: it goes on, and stops if you close it." to "Podés salir de la app: sigue, y para si la cerrás.",
    "Stop for now" to "Parar por ahora",
    "Get the words of this recording, written on this device." to "Sacá las palabras de esta grabación, escritas en este dispositivo.",
    "The words go up to {time}." to "Las palabras llegan hasta {time}.",
    "Get the words" to "Sacar las palabras",
    "Go on getting the words" to "Seguir sacando las palabras",
    "Graba needs its speech model once: {size}. It stays on this device, and after that no internet is needed." to
        "Graba necesita su modelo de voz una sola vez: {size}. Queda en este dispositivo y después no hace falta internet.",
    "Download {size} and get the words" to "Descargar {size} y sacar las palabras",
    "Getting the speech model: {got} of {size}" to "Descargando el modelo de voz: {got} de {size}",
    "The download didn't finish. Check the connection and try again." to "La descarga no terminó. Revisá la conexión y probá de nuevo.",
    "Language: {lang}" to "Idioma: {lang}",
    "What language is spoken?" to "¿Qué idioma se habla?",
    "Find out from the sound" to "Averiguarlo por el sonido",
    "English" to "Inglés", "Spanish" to "Español", "Portuguese" to "Portugués", "French" to "Francés", "German" to "Alemán",
    "Italian" to "Italiano", "Catalan" to "Catalán",
    "Get the words again" to "Sacar las palabras de nuevo",
    "Get the words again?" to "¿Sacar las palabras de nuevo?",
    "The words you corrected by hand are replaced too." to "Las palabras que corregiste a mano también se reemplazan.",
    "The words are written again from the start, in {lang}." to "Las palabras se escriben de nuevo desde el principio, en {lang}.",
    "Write them again" to "Escribirlas de nuevo",
    "Correct the words at {time}" to "Corregir las palabras en {time}",
    "Correct these words" to "Corregir estas palabras",
    "Play from here" to "Reproducir desde acá",
    "Play" to "Reproducir",
    "Back 10 seconds" to "10 segundos atrás",
    "Forward 10 seconds" to "10 segundos adelante",
    "Speed {x}" to "Velocidad {x}",
    "Sound of the recording: tap to go to a place" to "Sonido de la grabación: tocá para ir a un momento",
    "Share the words" to "Compartir las palabras",
    "Copy the words" to "Copiar las palabras",
    "Save the words (.txt)" to "Guardar las palabras (.txt)",
    "Save as subtitles (.srt)" to "Guardar como subtítulos (.srt)",
    "Share the sound" to "Compartir el sonido",
    "Save the sound (.wav)" to "Guardar el sonido (.wav)",
    "A word said in any recording" to "Una palabra dicha en cualquier grabación",
    "More than 500 found: add another word." to "Más de 500 encontradas: agregá otra palabra.",
    "1 found" to "1 encontrada", "{n} found" to "{n} encontradas",
    "Speech model" to "Modelo de voz",
    "Quick" to "Rápido",
    "More exact" to "Más exacto",
    "Good for clear speech. {size}." to "Bien para voces claras. {size}.",
    "Better with noise and accents, about 3 times slower. {size}." to "Mejor con ruido y acentos, unas 3 veces más lento. {size}.",
    "On this device." to "Está en este dispositivo.",
    "Removed: {size} free again" to "Quitado: {size} libres de nuevo",
    "Language of new recordings" to "Idioma de las grabaciones nuevas",
    "Look" to "Aspecto",
    "Same as the system" to "Igual que el sistema",
    "Light" to "Claro",
    "Dark" to "Oscuro",
    "Recordings take {size} on this device. They are kept only here: save or share the ones you need elsewhere." to
        "Las grabaciones ocupan {size} en este dispositivo. Se guardan solo acá: guardá o compartí las que necesites en otro lado.",
    "This file has no sound Graba can read." to "Este archivo no tiene sonido que Graba pueda leer.",
    "The file couldn't be written: the device may be full." to "No se pudo escribir el archivo: puede que el dispositivo esté lleno.",
    "This recording is too long. Stop and start a new one." to "Esta grabación es demasiado larga. Terminala y empezá otra.",
    "The speech model is damaged. Get it again in Settings." to "El modelo de voz está dañado. Descargalo de nuevo en Ajustes.",
    "The speech engine stopped. Try again." to "El motor de voz se detuvo. Probá de nuevo.",
    "This recording's saved words can't be read." to "No se pueden leer las palabras guardadas de esta grabación.",
    "This device ran out of memory for that. Close other apps and try again." to "Al dispositivo no le alcanzó la memoria. Cerrá otras apps y probá de nuevo.",
    "Something went wrong. Try again." to "Algo salió mal. Probá de nuevo.",
    // feedback (same words as the other apps)
    "Send feedback" to "Enviar comentarios",
    "Send" to "Enviar",
    "Sending…" to "Enviando…",
    "Thanks! Your message was sent." to "¡Gracias! Tu mensaje se envió.",
    "Hide what's sent" to "Ocultar qué se envía",
    "See what's sent" to "Ver qué se envía",
    "Include technical details" to "Incluir detalles técnicos",
    "App version, system and whether the speech engine started. Never your recordings, their words or their names." to
        "Versión de la app, sistema y si arrancó el motor de voz. Nunca tus grabaciones, sus palabras ni sus nombres.",
    "It couldn't be sent. Check your connection and try again, or write to hello@jurisgames.com." to
        "No se pudo enviar. Revisá la conexión y probá de nuevo, o escribí a hello@jurisgames.com.",
    "It goes to the person who makes this app. Thanks for helping!" to "Le llega a quien hace esta app. ¡Gracias por ayudar!",
    "That email doesn't look right." to "Ese email no parece correcto.",
    "The technical details are too big. Untick them and send again." to "Los detalles técnicos son demasiado grandes. Destildalos y enviá de nuevo.",
    "Too many reports from this network today. Please try again tomorrow, or write to hello@jurisgames.com." to
        "Demasiados mensajes desde esta red hoy. Probá de nuevo mañana o escribí a hello@jurisgames.com.",
    "What happened, or what would make it better?" to "¿Qué pasó, o qué la haría mejor?",
    "Write a few words first." to "Escribí algunas palabras primero.",
    "Your email, if you'd like an answer (optional)" to "Tu email, si querés una respuesta (opcional)",
    "Something isn't working" to "Algo no funciona",
    "An idea" to "Una idea",
    "Something else" to "Otra cosa",
)
