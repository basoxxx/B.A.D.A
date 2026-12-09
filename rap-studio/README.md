# Rap Studio

App Android per registrare rap e trap sopra una base, con autotune, EQ, compressore e riverbero in tempo reale.
Vive nello stesso repo di Offtrack (B.A.D.A) ma è un'app separata: si installa e si aggiorna da sola.

## Installazione

1. Apri le [release del repo](https://github.com/basoxxx/B.A.D.A/releases) e scarica `rapstudio.apk` dall'ultima release **Rap Studio** (tag `studio-v…`).
2. Aprilo e consenti l'installazione da questa fonte.
3. Da quel momento l'app controlla da sola le nuove versioni (Impostazioni → Aggiornamenti). La prima volta Android chiede conferma; dalla seconda in poi, su Android 12+, può aggiornarsi senza chiedere.

## FreeMusic (solo musica)

Dallo stesso codice esce anche **FreeMusic** (`freemusic.apk` nella stessa release, pacchetto `app.bada.freemusic`): solo la parte musica, con icona verde, schede in basso come Spotify (Home, Cerca, La tua libreria, Impostazioni), niente microfono. Si installa accanto a Rap Studio. Condividendo verso FreeMusic un link di YouTube lo ascolti subito; un link di playlist YouTube/Spotify la importa.

**Android Auto** (entrambe le app): DJ Baso, Brani che ti piacciono, playlist, recenti, consigliati, offline e ricerca a voce. Le app installate fuori dal Play Store compaiono in Android Auto solo dopo aver attivato "Origini sconosciute" nelle impostazioni sviluppatore di Android Auto (tocca più volte "Versione" nelle impostazioni di Android Auto).

## Collegamento

Adattatore USB-C con DAC e microfono → splitter TRRS: spina rosa al microfono, verde alla cassa.
L'uscita è sempre mono (lo stesso segnale sui due canali), quindi una cassa con un solo ingresso riceve base e voce.
Il Bluetooth funziona solo per ascoltare: per registrare ha troppo ritardo.
Senza adattatore va bene anche il microfono del telefono: ti senti in cassa con l'autotune, Android toglie l'eco e se la voce inizia a fischiare l'app la abbassa da sola. Con cuffie o USB il ritorno è più pulito.

## Cosa fa

- **Studio**: base in sottofondo e voce in diretta. Si sceglie uno **stile voce** (Trap Auto-Tune, Trap melodico, Armonie, Drill, Rap pulito, Voce naturale, Radio/Lo-fi) e si ritocca con 5 manopole semplici: Autotune, Brillantezza, Corpo, Spazio, Volume base. "Regola mic" imposta da solo il volume del microfono.
- **Autotune PSOLA**: cambia la nota senza cambiare il timbro (niente voce da scoiattolo), nota stabile anche con il vibrato, velocità da naturale (250 ms) a robot, armonie automatiche in scala (terza, quinta, ottava sotto/sopra). Tonalità e BPM vengono presi dalla base in automatico.
- **Catena voce da studio**: noise gate, pulizia del rimbombo, EQ (corpo/presenza/aria), de-esser, compressore con ginocchio morbido, saturazione, doppia voce, eco a tempo con la base, riverbero con pre-delay.
- **Basi**: ricerca su YouTube e download dell'audio con [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor); browser interno per NCS, Pixabay Music, Free Music Archive, ccMixter e Looperman (ogni download diventa una base); import da file, da link o da "Condividi" di qualsiasi app.
- **Crea base** (Basi → ✨ Crea): generatore di basi trap dentro l'app. Stile (Trap, Dark, Melodico, Drill NY, Drill UK, Jersey club, Boom bap, Lo-fi, Reggaeton, Afro), strumento (campane, piano, Rhodes, pluck, synth, marimba, pad, flauto), tonalità, BPM, lunghezza, hi-hat roll e glide dell'808. Ogni volta esce una base nuova con intro, ritornelli, strofe e outro; è tua e si può pubblicare senza licenze.
- **Riascolto immediato (come Voloco)**: finita la registrazione premi Play e senti subito base e voce, senza aspettare il mix. Mentre ascolti tocchi uno stile voce e lo senti cambiare in diretta sulla tua voce; uscendo dal riascolto la take lo tiene. Il Play in Canzoni fa lo stesso.
- **Voci a strati (layer)**: in riascolto il tasto a strati registra un'altra voce sopra la take (doppia, adlib, armonia), mentre senti base e voci già fatte; fino a 8 voci, ognuna col suo stile e volume (Canzoni). L'export le mette tutte insieme.
- **Preset tuoi**: Effetti, "Salva questo suono" e il preset compare nel carosello.
- **Importa una voce** (Canzoni): un a cappella registrato altrove passa negli effetti e si riascolta sulla base come una take.
- **Calibrazione cassa e microfono**: alla prima registrazione (o da Effetti / Impostazioni) la cassa fa un suono di prova e tu rappi 5 secondi; l'app misura quanto la cassa rientra nel microfono e imposta la base più alta possibile e la voce in cassa più alta possibile senza fischi e senza sporcare la voce. Se una cassa collegata con l'adattatore rientra molto, prova da sola la cancellazione dell'eco e la tiene se aiuta.
- **Anti-fischio**: se la voce in cassa inizia a fischiare, il fischio viene trovato e tolto solo su quella frequenza (la registrazione resta pulita).
- **Interruttori veloci** nello Studio: "Voce in cassa" (ritorno del microfono) e "Autotune" con la tonalità.
- **Registra sopra (punch-in)**: torni indietro sulla base dentro l'ultima take e premi REC: la nuova parte sostituisce la vecchia solo nel tratto che registri, con dissolvenza di 10 ms. "Nuova take" per registrare a parte.
- **Musica (MusicaLibera)**: player stile Spotify con ricerca YouTube senza pubblicità, riproduzione in background con notifica e schermata di blocco, coda, casuale, ripeti, download in Musica/MusicaLibera e libreria del telefono. Grafica da app di musica (Home con scelte rapide, più ascoltati e offline; Cerca; Libreria). **Playlist**: si creano mentre ascolti (menu del brano, Aggiungi a playlist), si **importano da Spotify e da YouTube Music/YouTube** (link di una playlist pubblica, oppure un elenco "Artista - Titolo") e con **⬇ Scarica tutto** finiscono sul telefono, 2 brani alla volta. **Pronti subito**: i 2 brani successivi si precaricano mentre ascolti e, quando la coda finisce, la riproduzione automatica aggiunge 5 brani simili. **Offline**: i brani che ascolti spesso (o che scegli "Tieni offline", anche una playlist intera) restano nel telefono e suonano senza internet. **DJ Baso**: in cima alla Home, una radio che sceglie per te (due scoperte, un tuo preferito, un brano simile a quello che ascolti) e ogni tanto parla sopra l'inizio del brano, con la musica abbassata, per dirti cosa mette e perché; la voce si spegne dalla schermata In riproduzione. **Coda**: Riproduci dopo, sposta su/giù, togli, svuota i prossimi, salva la coda come playlist; la coda e il punto del brano restano anche chiudendo l'app. **Consigliati per te**: in Home, brani nuovi scelti dai simili di quelli che ascolti di più e di recente (prima quelli che tornano per più brani, massimo 3 per artista), più le righe "Perché hai ascoltato ..." con il tasto Radio. Nella sezione Musica il microfono è spento: non senti la tua voce. Ogni brano, dal menu, dal mini-player (microfono) o dalla schermata In riproduzione, si può **usare come base** nello Studio.
- **Audio stabile**: il microfono passa da un piccolo serbatoio elastico (niente buchi = niente gracchiare) e il buffer d'uscita si allarga da solo se il telefono non sta al passo.
- **Testo**: blocco note nello Studio, salvato per ogni base, in grande mentre registri.
- **Canzoni**: viene salvata anche la voce pulita, quindi **stile e tonalità si cambiano dopo aver registrato**. Volume base/voce, sync fine al millisecondo, export in M4A con base e voce insieme, salvataggio in Musica/Rap Studio e condivisione (WhatsApp ecc.) con i crediti della base nel messaggio.

## Licenze delle basi

Badge verde: fonte con licenza gratuita (NCS, Pixabay, FMA, ccMixter, Looperman), da usare seguendo la sua licenza (spesso basta il credito, che l'app aggiunge da sola).
Badge giallo: YouTube o web generico. Va bene per uso personale; per pubblicare compra la licenza dal produttore.
Scaricare da YouTube va contro i loro termini di servizio: è una scelta dell'utente.

## Sviluppo

```
cd rap-studio
gradle testStudioDebugUnitTest assembleStudioRelease assembleFreemusicRelease   # serve Android SDK + NDK 27
g++ -O2 -std=c++17 -Iapp/src/main/cpp tests/dsp_test.cpp && ./a.out   # test del motore audio sul PC
./a.out --wav cartella                                                  # scrive esempi audio dell'autotune
```

- `app/src/main/cpp/dsp.h`: catena voce (YIN, PSOLA con armonie, gate, EQ, de-esser, compressore, doppia voce, eco, riverbero), C++ puro. `processOffline` riapplica gli effetti a una voce pulita.
- `app/src/main/cpp/engine.cpp`: Oboe a bassa latenza, mix mono con la base, registrazione senza perdite.
- `app/src/main/java/app/bada/rapstudio/audio/BeatGen.kt`: sintesi della base (batteria, 808, melodia, pad, mix).
- `app/src/androidTest/.../AppFlowTest.kt`: test su emulatore Android (job `emulator` del workflow) che usa l'app passo passo e salva gli screenshot.
- CI: `.github/workflows/rapstudio.yml` parte solo se cambia `rap-studio/` e pubblica la release `studio-v1.0.N`
  (`--latest=false`, così l'aggiornamento di Offtrack continua a vedere solo le sue).

Rap Studio usa NewPipeExtractor (GPLv3), Oboe e OkHttp (Apache 2.0).
