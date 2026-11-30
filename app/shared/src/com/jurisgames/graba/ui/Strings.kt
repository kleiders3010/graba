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
    "Another app is using the microphone (a call or another recorder). Close it and try again." to
        "Otra app está usando el micrófono (una llamada u otra grabadora). Cerrala y probá de nuevo.",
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
    "Rename" to "Renombrar",
    "Copied" to "Copiado",
    "Copied. Paste it with Ctrl+V into an email, a chat or a folder." to "Copiado. Pegalo con Ctrl+V en un mail, un chat o una carpeta.",
    "Saved: {name}" to "Guardado: {name}",
    "These have no sound Graba can read: {names}" to "Estos no tienen sonido que Graba pueda leer: {names}",
    "Share" to "Compartir",
    "Graba is working" to "Graba está trabajando",
    "Deleted: {title}" to "Borrada: {title}",
    "No speech heard" to "No se oyó a nadie hablar",
    "No speech was heard in this recording." to "En esta grabación no se oyó a nadie hablar.",
    "1 word" to "1 palabra", "{n} words" to "{n} palabras",
    "about a minute left" to "falta alrededor de un minuto",
    "about {n} minutes left" to "faltan alrededor de {n} minutos",
    "Stop for now" to "Parar por ahora",
    "Graba needs its speech model once: {size}. It stays on this device, and after that no internet is needed." to
        "Graba necesita su modelo de voz una sola vez: {size}. Queda en este dispositivo y después no hace falta internet.",
    "Getting the speech model: {got} of {size}" to "Descargando el modelo de voz: {got} de {size}",
    "Language: {lang}" to "Idioma: {lang}",
    "What language is spoken?" to "¿Qué idioma se habla?",
    "Find out from the sound" to "Detectarlo solo",
    "English" to "Inglés", "Spanish" to "Español", "Portuguese" to "Portugués", "French" to "Francés", "German" to "Alemán",
    "Italian" to "Italiano", "Catalan" to "Catalán",
    "Play from here" to "Reproducir desde acá",
    "Play" to "Reproducir",
    "Back 10 seconds" to "10 segundos atrás",
    "Forward 10 seconds" to "10 segundos adelante",
    "Speed {x}" to "Velocidad {x}",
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
    "On this device." to "Ya está en este dispositivo.",
    "Removed: {size} free again" to "Listo: se liberaron {size}",
    "Language of new recordings" to "Idioma de las grabaciones nuevas",
    "Look" to "Aspecto",
    "Same as the system" to "Igual que el sistema",
    "Light" to "Claro",
    "Dark" to "Oscuro",
    "This file has no sound Graba can read." to "Este archivo no tiene sonido que Graba pueda leer.",
    "The file couldn't be written: the device may be full." to "No se pudo escribir el archivo: puede que el dispositivo esté lleno.",
    "This recording is too long. Stop and start a new one." to "Esta grabación es demasiado larga. Terminala y empezá otra.",
    "The speech engine stopped. Try again." to "El motor de voz se detuvo. Probá de nuevo.",
    "This recording's saved words can't be read." to "No se pueden leer las palabras guardadas de esta grabación.",
    "This device ran out of memory for that. Close other apps and try again." to "Al dispositivo no le alcanzó la memoria. Cerrá otras apps y probá de nuevo.",
    "Something went wrong. Try again." to "Algo salió mal. Probá de nuevo.",
    // 2026-11-29 cold review (U-G13): "transcribe" / "pasar a texto" for the job, "text" for what it makes
    "Voice note {date}" to "Nota de voz {date}",
    "A recording was cut short at {time}. What was recorded is kept: {title}" to "Una grabación se cortó en {time}. Lo grabado se guardó: {title}",
    "There isn't room for the speech model: it needs {size} free. Free some space and try again." to "No hay lugar para el modelo de voz: necesita {size} libres. Liberá espacio y probá de nuevo.",
    "The speech model is ready. 1 more recording isn't transcribed yet." to "El modelo de voz está listo. Hay 1 grabación más sin pasar a texto.",
    "The speech model is ready. {n} more recordings aren't transcribed yet." to "El modelo de voz está listo. Hay {n} grabaciones más sin pasar a texto.",
    "Transcribe" to "Pasar a texto",
    "The download stopped: the connection was lost. Try again: it goes on from where it stopped." to "La descarga se cortó: se perdió la conexión. Probá de nuevo: sigue desde donde quedó.",
    "The speech model couldn't be saved: the device may be full. Free some space and try again." to "No se pudo guardar el modelo de voz: puede que el dispositivo esté lleno. Liberá espacio y probá de nuevo.",
    "Transcribing {title} stopped Graba twice at the same place. Open it to try again." to "Pasar a texto {title} detuvo Graba dos veces en el mismo lugar. Abrila para probar de nuevo.",
    "Transcribed: {title}" to "Pasada a texto: {title}",
    "Transcribing: {title}" to "Pasando a texto: {title}",
    "Graba recordings {date}" to "Grabaciones de Graba {date}",
    "Saving the sound…" to "Guardando el sonido…",
    "Saving all recordings…" to "Guardando todas las grabaciones…",
    "Saving…" to "Guardando…",
    "The speech model is damaged. Open the recording and tap Download to get it again." to "El modelo de voz está dañado. Abrí la grabación y tocá Descargar para bajarlo de nuevo.",
    "Saved in {place}: {name}" to "Guardado en {place}: {name}",
    "Getting the speech model: {p}% done" to "Descargando el modelo de voz: {p}% listo",
    "Adding {name}…" to "Agregando {name}…",
    "Open an audio file" to "Abrir un audio",
    "Open settings" to "Abrir ajustes",
    "Try again" to "Probar de nuevo",
    "Graba isn't allowed to use the microphone. In the settings, open Permissions and allow the microphone." to "Graba no tiene permiso para usar el micrófono. En los ajustes, abrí Permisos y permití el micrófono.",
    "Graba isn't allowed to use the microphone. Allow it in the system settings, then try again." to "Graba no tiene permiso para usar el micrófono. Permitilo en los ajustes del sistema y probá de nuevo.",
    "This device has no microphone Graba can use. Plug one in, or open an audio file instead." to "Este dispositivo no tiene un micrófono que Graba pueda usar. Conectá uno, o abrí un audio.",
    "Transcribing… {p}%" to "Pasando a texto… {p}%",
    "Waiting for its turn to be transcribed" to "Esperando su turno para pasar a texto",
    "Transcribed up to {time}" to "Pasada a texto hasta {time}",
    "Not transcribed yet" to "Todavía sin pasar a texto",
    "Silent" to "En silencio",
    "Hears you" to "Te escucha",
    "Graba hears nothing: check that the microphone is on and not muted." to "Graba no escucha nada: fijate que el micrófono esté prendido y sin silenciar.",
    "This device has room for about 1 more minute." to "Al dispositivo le queda lugar para 1 minuto más, más o menos.",
    "This device has room for about {n} more minutes." to "Al dispositivo le queda lugar para unos {n} minutos más.",
    "Making a smaller copy for sending…" to "Haciendo una copia más liviana para mandar…",
    "Share the text" to "Compartir el texto",
    "Copy the text" to "Copiar el texto",
    "Save the text (.txt)" to "Guardar el texto (.txt)",
    "Transcribe again" to "Pasar a texto de nuevo",
    "Transcribe again?" to "¿Pasar a texto de nuevo?",
    "It couldn't be deleted. Try again." to "No se pudo borrar. Probá de nuevo.",
    "Name it (optional)" to "Ponele un nombre (opcional)",
    "Skip" to "Omitir",
    "Sound of the recording" to "Sonido de la grabación",
    "Go to a place" to "Ir a un momento",
    "Mark {n} · {time}" to "Marca {n} · {time}",
    "Back to what's playing" to "Volver a lo que suena",
    "The lines you corrected by hand are replaced too." to "Las líneas que corregiste a mano también se reemplazan.",
    "It is transcribed again from the start, in {lang}." to "Se pasa a texto de nuevo desde el principio, en {lang}.",
    "Correct the text at {time}" to "Corregir el texto en {time}",
    "Transcribing: {p}% done" to "Pasando a texto: {p}% listo",
    "Heard: {lang}" to "Se escucha: {lang}",
    "Not {lang}? Change" to "¿No es {lang}? Cambiar",
    "You can use other apps meanwhile. If Graba is closed, it goes on the next time you open it." to "Podés usar otras apps mientras tanto. Si Graba se cierra, sigue la próxima vez que la abras.",
    "This uses a lot of battery: best with the charger plugged in." to "Esto gasta mucha batería: mejor con el cargador enchufado.",
    "Correct this line" to "Corregir esta línea",
    "Transcribed up to {time}." to "Pasada a texto hasta {time}.",
    "Transcribe this recording, here on this device." to "Pasá esta grabación a texto, acá en tu dispositivo.",
    "Checking the speech model…" to "Revisando el modelo de voz…",
    "Keep Graba open until it finishes: the screen stays on." to "Dejá Graba abierta hasta que termine: la pantalla queda prendida.",
    "You're on mobile data: this uses {size} of your data plan." to "Estás con datos móviles: esto usa {size} de tu plan.",
    "Download {size} and transcribe" to "Descargar {size} y pasar a texto",
    "Continue transcribing" to "Seguir pasando a texto",
    "Your recordings" to "Tus grabaciones",
    "Recordings take {size} on this device and are not in the phone's own backups. Save a copy of all of them to keep them elsewhere." to
        "Las grabaciones ocupan {size} en este dispositivo y no están en las copias de seguridad del celular. Guardá una copia de todas para tenerlas en otro lado.",
    "Save all recordings" to "Guardar todas las grabaciones",
    "Bring back saved recordings" to "Recuperar grabaciones guardadas",
    "{name} isn't a Graba backup." to "{name} no es una copia de Graba.",
    "All the recordings in it are already here." to "Todas las grabaciones que tiene ya están acá.",
    "1 recording brought back; some couldn't be read." to "Se recuperó 1 grabación; algunas no se pudieron leer.",
    "{n} recordings brought back; some couldn't be read." to "Se recuperaron {n} grabaciones; algunas no se pudieron leer.",
    "1 recording brought back." to "Se recuperó 1 grabación.",
    "{n} recordings brought back." to "Se recuperaron {n} grabaciones.",
    "About Graba" to "Acerca de Graba",
    "Version {v}. Speech becomes text on this device with whisper.cpp; nothing you record is sent anywhere." to
        "Versión {v}. La voz se pasa a texto en este dispositivo con whisper.cpp; nada de lo que grabás se envía a ningún lado.",
    "Privacy" to "Privacidad",
    "Source code" to "Código fuente",
    "Recording and transcribing" to "Grabación y paso a texto",
    "Transcripts ready" to "Textos listos",
    "Transcription paused: open Graba to go on." to "El paso a texto quedó en pausa: abrí Graba para seguir.",
    "Graba is still working" to "Graba todavía está trabajando",
    "{what}. Close anyway? It goes on from here the next time." to "{what}. ¿Cerrar igual? Sigue desde acá la próxima vez.",
    "Getting the speech model" to "Descargando el modelo de voz",
    "Close" to "Cerrar",
    "Keep open" to "Dejar abierta",
    "Downloads" to "Descargas",
    "Internal storage" to "Almacenamiento interno",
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
    "Stopped: {n} of {m} brought in." to "Detenido: se trajeron {n} de {m}.",
    "Bring in the rest" to "Traer el resto",
    "Adding {name} ({n} of {m})…" to "Agregando {name} ({n} de {m})…",
    "Stop" to "Detener",
)
