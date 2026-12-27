package io.github.artcraftandroid.capcraft.ai

import java.util.Locale

/** The assistant's own words, in French on a phone set to French and in English on any other. */
object AiText {
    internal val french: Boolean get() = Locale.getDefault().language == "fr"
    internal fun t(en: String, fr: String) = if (french) fr else en

    val title get() = t("AI assistant", "Assistant IA")
    val hint get() = t("Say or type what to do", "Dites ou écrivez ce qu'il faut faire")
    val listening get() = t("Listening…", "Je vous écoute…")
    val working get() = t("Working on it…", "Je m'en occupe…")
    val editing get() = t("Editing", "Montage en cours")
    val addMedia get() = t("Add photos or videos", "Ajouter des photos ou des vidéos")
    val undo get() = t("Undo", "Annuler")
    val undone get() = t("Undone", "Annulé")
    val settings get() = t("Assistant settings", "Réglages de l'assistant")
    val homeSetUp get() = t("Add your API key to edit by text or voice", "Ajoutez votre clé API pour monter au clavier ou à la voix")
    val homeReady get() = t("Ready. Open a project, then the AI tool", "Prêt. Ouvrez un projet, puis l'outil AI")
    val setUp get() = t("Add an API key", "Ajouter une clé API")
    val intro get() = t(
        "Tell me what to change, by typing or with the microphone, and I edit the timeline.",
        "Dites-moi quoi changer, au clavier ou au micro, et je modifie le montage.",
    )
    val introKey get() = t(
        "To start, add an API key: Gemini, OpenRouter, OmniRoute, Claude or OpenAI.",
        "Pour commencer, ajoutez une clé API : Gemini, OpenRouter, OmniRoute, Claude ou OpenAI.",
    )
    val examples
        get() = if (french) {
            listOf("Fais un spot de 10 secondes avec mes photos", "Crée un spot animé de 10 secondes avec ma photo", "Coupe ici et supprime la suite", "Mets un titre jaune au début", "Ajoute des fondus entre les clips", "Passe en 9:16 avec fond flou", "Enlève les silences", "Accélère ce clip 2x")
        } else {
            listOf("Make a 10-second spot from my photos", "Make a 10-second animated ad with my photo", "Cut here and delete the rest", "Add a yellow title at the start", "Dissolve between all clips", "Make it 9:16 with a blurred background", "Remove the silences", "Speed this clip up 2x")
        }

    fun made(n: Int) = t(if (n == 1) "1 edit made" else "$n edits made", if (n == 1) "1 modification faite" else "$n modifications faites")
    fun failed(op: String, why: String) = t("Not done - $op: $why", "Non fait - ${FRENCH_OPS[op] ?: op} : $why")

    private val FRENCH_OPS = mapOf(
        "split" to "couper", "delete" to "supprimer", "cutRange" to "retirer un passage", "trim" to "raccourcir",
        "move" to "déplacer", "moveTo" to "déplacer", "duplicate" to "dupliquer", "speed" to "vitesse",
        "reverse" to "inverser", "freeze" to "arrêt sur image", "volume" to "volume", "mute" to "couper le son",
        "fade" to "fondu sonore", "extractAudio" to "extraire le son", "matchLoudness" to "égaliser le volume", "denoise" to "réduire le bruit",
        "enhanceVoice" to "améliorer la voix", "voiceEffect" to "effet de voix", "removeSilences" to "enlever les silences", "filter" to "filtre",
        "effect" to "effet", "layer" to "effet", "adjust" to "réglages d'image", "transition" to "transition",
        "animate" to "animation", "transform" to "position", "frame" to "cadrage", "flip" to "miroir",
        "opacity" to "opacité", "text" to "texte", "editText" to "texte", "captions" to "sous-titres",
        "sound" to "effet sonore", "ratio" to "format", "background" to "arrière-plan", "toOverlay" to "mettre en incrustation",
        "toMain" to "mettre sur la piste principale", "openTool" to "ouvrir un outil", "motion" to "animation", "photos" to "photos à créer", "video" to "vidéo réaliste",
    )

    val service get() = t("Service", "Service")
    val key get() = t("API key", "Clé API")
    val keyOptional get() = t("API key (if your gateway asks for one)", "Clé API (si votre passerelle en demande une)")
    val getKey get() = t("Get a key", "Obtenir une clé")
    val address get() = t("Address", "Adresse")
    val addressHint get() = t(
        "The computer or server running OmniRoute. On your Wi-Fi: http://192.168.x.x:20128/v1. On the internet: https only.",
        "L'ordinateur ou le serveur où tourne OmniRoute. Sur votre Wi-Fi : http://192.168.x.x:20128/v1. Sur internet : https uniquement.",
    )
    val model get() = t("Model", "Modèle")
    val automatic get() = t("Automatic", "Automatique")
    val chooseModel get() = t("Choose from the list", "Choisir dans la liste")
    val voice get() = t("Voice language", "Langue de la voix")
    val phoneLanguage get() = t("Phone's", "Du téléphone")
    val test get() = t("Test", "Tester")
    val save get() = t("Save", "Enregistrer")
    val works get() = t("It works.", "Ça fonctionne.")
    val privacy get() = t(
        "The key is kept encrypted on this phone. What is sent to the service: your request and the timeline's description (clip names, times, on-screen texts). Never your videos or sound, and your photos only if you allow it above. The service may charge for each request. Dictation uses the phone's own speech recognition.",
        "La clé est gardée chiffrée sur ce téléphone. Ce qui est envoyé au service : votre demande et la description du montage (noms des clips, durées, textes à l'écran). Jamais vos vidéos ni vos sons, et vos photos seulement si vous l'autorisez ci-dessus. Le service peut facturer chaque demande. La dictée passe par la reconnaissance vocale du téléphone.",
    )

    val noMic get() = t("Allow the microphone to speak your commands.", "Autorisez le micro pour dicter vos commandes.")
    val noVoice get() = t(
        "This phone has no speech recognition. Install or enable Google's app, or use the microphone key of your keyboard.",
        "Ce téléphone n'a pas de reconnaissance vocale. Installez ou activez l'application Google, ou utilisez le micro de votre clavier.",
    )
    val notHeard get() = t("I heard nothing. Try again closer to the microphone.", "Je n'ai rien entendu. Réessayez plus près du micro.")
    val voiceNetwork get() = t("Speech recognition needs the internet for this language.", "La reconnaissance vocale a besoin d'internet pour cette langue.")
    val voiceLanguage get() = t("The phone cannot recognise this language. Change it in the settings.", "Le téléphone ne reconnaît pas cette langue. Changez-la dans les réglages.")
    val voiceFailed get() = t("Speech recognition failed. Try again.", "La reconnaissance vocale a échoué. Réessayez.")

    /** What the assistant is at while it makes an animation; [share] is what is filmed of it. */
    fun making(share: Float) =
        if (share <= 0f) t("Designing the animation…", "Création de l'animation…")
        else t("Drawing the animation: ${(share * 100).toInt()}%", "Rendu de l'animation : ${(share * 100).toInt()} %")
    val made get() = t("The animation is on the timeline. Tell me what to change: colours, texts, pace.", "L'animation est sur la timeline. Dites-moi quoi changer : les couleurs, les textes, le rythme.")
    val shots get() = t("Photos to make", "Photos à créer")
    val shotsIntro get() = t(
        "Open Gemini or ChatGPT: your photo and the text go along. Send, save the picture on the phone, then come back here: I bring it in by myself.",
        "Ouvrez Gemini ou ChatGPT : votre photo et le texte partent avec. Envoyez, enregistrez l'image sur le téléphone, puis revenez ici : je l'importe tout seul.",
    )
    fun shotSent(number: Int) = t(
        "Text $number is copied too: paste it if it is missing. Save the picture, then come back here.",
        "Le texte $number est aussi copié : collez-le s'il manque. Enregistrez l'image, puis revenez ici.",
    )
    val shotsBlind get() = t(
        "I may not see your pictures: allow access to photos, or choose the picture yourself.",
        "Je ne vois pas vos images : autorisez l'accès aux photos, ou choisissez l'image vous-même.",
    )
    val shotsPick get() = t("Choose the picture", "Choisir l'image")
    val shotCopy get() = t("Copy the text", "Copier le texte")
    val shotAgain get() = t("Redo", "Refaire")
    val shotsMake get() = t("Make it with these photos", "Créer avec ces photos")
    val shotsDrop get() = t("Give up", "Abandonner")
    val shotsThere get() = t("The photos are here. I am making the animation.", "Les photos sont là. Je crée l'animation.")
    val shotUnread get() = t("That picture could not be opened. Save it again.", "Cette image ne s'ouvre pas. Enregistrez-la à nouveau.")
    val handTitle get() = t("Automatic with Gemini (beta)", "Automatique avec Gemini (bêta)")
    val handAsk get() = t(
        "CapCraft can send the requests in Gemini and save the pictures for you, one after the other.\n\nFor that it uses Android's accessibility service. It reads what Gemini shows on the screen, to find the text field and the Send and Save buttons, and taps them. Nothing it reads is kept or sent. It works only during a list of photos, never in another app, and a Stop button stays in sight.\n\nThe first time, it may ask you to show it a button.\n\nTurn on “CapCraft: photos with Gemini” in the next screen. If Android refuses, open the phone's settings, Apps, CapCraft, menu ⋮, “Allow restricted settings”.",
        "CapCraft peut envoyer les demandes dans Gemini et enregistrer les images à votre place, l'une après l'autre.\n\nPour cela, il utilise le service d'accessibilité d'Android. Il lit ce que Gemini affiche à l'écran, pour trouver le champ de texte et les boutons Envoyer et Enregistrer, et il les touche. Rien de ce qu'il lit n'est gardé ni envoyé. Il ne travaille que pendant une liste de photos, jamais dans une autre application, et un bouton Stop reste affiché.\n\nLa première fois, il peut vous demander de lui montrer un bouton.\n\nActivez « CapCraft : photos avec Gemini » dans l'écran suivant. Si Android refuse, ouvrez les paramètres du téléphone, Applications, CapCraft, menu ⋮, « Autoriser les paramètres restreints ».",
    )
    val handAgree get() = t("I agree, open the settings", "J'accepte, ouvrir les réglages")
    val handNo get() = t("Not now", "Pas maintenant")
    val handOff get() = t("Turn on “CapCraft: photos with Gemini” in the accessibility settings, then come back.", "Activez « CapCraft : photos avec Gemini » dans les réglages d'accessibilité, puis revenez.")
    val handReady get() = t("Ready: press Gemini, I do the rest.", "Prêt : touchez Gemini, je fais la suite.")
    val handForget get() = t("Show the buttons again", "Remontrer les boutons")
    val handStopped get() = t("Automatic stopped. Go on by hand, or press Gemini again.", "Automatique arrêté. Continuez à la main, ou touchez Gemini à nouveau.")
    val handWrites get() = t("CapCraft writes the request…", "CapCraft écrit la demande…")
    val handWaits get() = t("Waiting for the picture…", "J'attends l'image…")
    val handSaves get() = t("Saving the picture…", "J'enregistre l'image…")
    val handShowField get() = t("I cannot find the text field. Paste the text yourself, then show me the Send button.", "Je ne trouve pas le champ de texte. Collez le texte vous-même, puis montrez-moi le bouton Envoyer.")
    val handShowSend get() = t("Show me the Send button.", "Montrez-moi le bouton Envoyer.")
    val handShowSave get() = t("When the picture is ready, show me the button that saves it.", "Quand l'image est prête, montrez-moi le bouton qui l'enregistre.")
    val handShowNext get() = t("Nothing saved yet. Show me the next button.", "Rien d'enregistré pour l'instant. Montrez-moi le bouton suivant.")
    val handNothing get() = t("There is no button there.", "Il n'y a pas de bouton à cet endroit.")
    val handShow get() = t("Show", "Montrer")
    val handTouch get() = t("Touch the button now", "Touchez le bouton maintenant")
    val handStop get() = t("Stop", "Stop")
    val shotSame get() = t("This is the same picture as before. Make another one.", "C'est la même image que la précédente. Refaites-en une.")
    val sees get() = t("Show my photos to the AI", "Montrer mes photos à l'IA")
    val seesHint get() = t(
        "Small copies of the project's photos are sent to the service you chose, with each request. It then writes better requests, and checks each picture you have made.",
        "De petites copies des photos du projet sont envoyées au service choisi, à chaque demande. Il écrit alors de meilleures demandes et vérifie chaque image créée.",
    )
    fun shotChecking(n: Int) = t("Photo $n is here. The AI is looking at it…", "Photo $n reçue. L'IA la regarde…")
    fun shotDoubt(n: Int, why: String) = t("Photo $n may not fit: $why\nMake it again, or go on.", "La photo $n ne convient peut-être pas : $why\nRefaites-la, ou continuez.")
    val shotsReady get() = t("All the photos are here. Redo the one that does not fit, or make the animation.", "Toutes les photos sont là. Refaites celle qui ne va pas, ou créez l'animation.")
    val noVoiceOver get() = t(
        "The phone has no voice for the voice-over: install one in the text-to-speech settings, or record it.",
        "Le téléphone n'a pas de voix pour la voix off : installez-en une dans les réglages de synthèse vocale, ou enregistrez-la.",
    )
    val templates get() = t("Ready-made ads", "Modèles de spots")
    fun templateAsked(name: String) = t("Ready-made ad: $name", "Modèle de spot : $name")
    val templateNote get() = t(
        "Free, without a key. Uses the photos of the timeline, up to four, in their order. What you leave empty is not shown.",
        "Gratuit, sans clé. Utilise les photos de la timeline, quatre au plus, dans leur ordre. Ce que vous laissez vide n'apparaît pas.",
    )
    val templateThing get() = t("Product name", "Nom du produit")
    val templateShop get() = t("Shop name", "Nom de la boutique")
    val templateLine get() = t("Tagline", "Accroche")
    val templatePrice get() = t("Price", "Prix")
    val templateWhen get() = t("Date", "Date")
    val templateOld get() = t("Old price", "Ancien prix")
    val templateContact get() = t("Contact or address", "Contact ou adresse")
    val templateMake get() = t("Make the ad", "Créer le spot")
    val video get() = t("Realistic AI video", "Vidéo IA réaliste")
    fun videoWhat(seconds: Int, prompt: String) = "$seconds s, 720p\n$prompt"
    fun price(name: String, dollars: Double) = "$name · " + String.format(java.util.Locale.US, "%.2f", dollars).let { if (french) it.replace('.', ',') else it } + " $"
    val videoPricing get() = t("Asking for today's price…", "Je demande le prix du jour…")
    val videoNoKey get() = t("This needs an OpenRouter key with credit. Add it in the assistant settings, then ask again.", "Il faut une clé OpenRouter avec du crédit. Ajoutez-la dans les réglages de l'assistant, puis redemandez.")
    val videoNote get() = t(
        "Paid by your OpenRouter account once pressed, whatever the result. Your photo is sent to the video model. No sound.",
        "Payée par votre compte OpenRouter dès que vous touchez le prix, quel que soit le résultat. Votre photo est envoyée au modèle vidéo. Sans son.",
    )
    val videoFilming get() = t("The model is filming. This takes from one to several minutes…", "Le modèle filme. Cela prend d'une à plusieurs minutes…")
    val videoMade get() = t("The video is on the timeline.", "La vidéo est sur la timeline.")
    val videoName get() = t("AI video", "Vidéo IA")
    val videoFound get() = t("A video paid for earlier was not received. I am fetching it.", "Une vidéo déjà payée n'était pas arrivée. Je la récupère.")
    val videoLater get() = t(
        "Stopped. If the video had been sent it stays paid for: I will fetch it the next time this project is opened.",
        "Arrêté. Si la vidéo était déjà partie, elle reste payée : je la récupérerai à la prochaine ouverture de ce projet.",
    )
    val stopped get() = t("Animation stopped.", "Animation arrêtée.")

    fun problem(e: Throwable): String {
        if (e is AiHalt) return when (e.reason) {
            AiHalt.Reason.SCRIPT -> t("The model wrote an animation that does not run. Try again, or choose a stronger model in the settings.", "Le modèle a écrit une animation qui ne fonctionne pas. Réessayez, ou choisissez un modèle plus puissant dans les réglages.") + "\n" + e.detail.take(160)
            AiHalt.Reason.PICTURE -> t("This photo cannot be opened: ${e.detail}", "Impossible d'ouvrir cette photo : ${e.detail}")
            AiHalt.Reason.WEBVIEW -> t("Animations need an up-to-date Android System WebView. Update it in the Play Store, then try again.", "Les animations demandent « Android System WebView » à jour. Mettez-le à jour dans le Play Store, puis réessayez.")
            AiHalt.Reason.PHONE -> t("The phone could not make the animation. Close other apps and try again, or ask for a shorter one.", "Le téléphone n'a pas pu créer l'animation. Fermez d'autres applications et réessayez, ou demandez-la plus courte.") + "\n" + e.detail.take(160)
        }
        if (e !is AiException) return t("Something went wrong. Try again.", "Un problème est survenu. Réessayez.")
        val detail = if (e.detail.isBlank()) "" else "\n${e.detail}"
        return when (e.reason) {
            AiException.Reason.KEY -> t("The service refused the key. Check it in the settings.", "Le service a refusé la clé. Vérifiez-la dans les réglages.") + detail
            AiException.Reason.CREDIT -> t("The account behind this key has no credit left.", "Le compte lié à cette clé n'a plus de crédit.") + detail
            AiException.Reason.LIMIT -> t("Too many requests for this key. Wait a little, or change model.", "Trop de demandes pour cette clé. Patientez un peu, ou changez de modèle.") + detail
            AiException.Reason.MODEL -> t("This model is not available with this key. Choose another in the settings.", "Ce modèle n'est pas disponible avec cette clé. Choisissez-en un autre dans les réglages.") + detail
            AiException.Reason.NETWORK -> t("The service cannot be reached. Check the connection and the address.", "Service injoignable. Vérifiez la connexion et l'adresse.")
            AiException.Reason.TIMEOUT -> t("The service took too long to answer. Try again.", "Le service met trop de temps à répondre. Réessayez.")
            AiException.Reason.SERVICE -> t("The service had a problem.", "Le service a rencontré un problème.") + detail
            AiException.Reason.ANSWER -> t("The answer could not be read. Try again, or change model.", "Réponse illisible. Réessayez, ou changez de modèle.")
            AiException.Reason.REFUSED -> t("The service declined to answer.", "Le service a refusé de répondre.")
            AiException.Reason.ADDRESS -> t("This address cannot be used. On the internet it must start with https://", "Adresse inutilisable. Sur internet, elle doit commencer par https://")
        }
    }
}
