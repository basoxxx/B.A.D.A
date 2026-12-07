# Rap Studio

App Android per registrare rap e trap sopra una base, con autotune, EQ, compressore e riverbero in tempo reale.
Vive nello stesso repo di Offtrack (B.A.D.A) ma è un'app separata: si installa e si aggiorna da sola.

## Installazione

1. Apri le [release del repo](https://github.com/basoxxx/B.A.D.A/releases) e scarica `rapstudio.apk` dall'ultima release **Rap Studio** (tag `studio-v…`).
2. Aprilo e consenti l'installazione da questa fonte.
3. Da quel momento l'app controlla da sola le nuove versioni (Impostazioni → Aggiornamenti). La prima volta Android chiede conferma; dalla seconda in poi, su Android 12+, può aggiornarsi senza chiedere.

## Collegamento

Adattatore USB-C con DAC e microfono → splitter TRRS: spina rosa al microfono, verde alla cassa.
L'uscita è sempre mono (lo stesso segnale sui due canali), quindi una cassa con un solo ingresso riceve base e voce.
Il Bluetooth funziona solo per ascoltare: per registrare ha troppo ritardo.

## Cosa fa

- **Studio**: base in sottofondo, voce in diretta con autotune (tonalità, scala, velocità, intensità), EQ a 3 bande, compressore, riverbero, preset (Trap, Melodico, Naturale, Rap secco). La tonalità della base viene stimata in automatico.
- **Basi**: ricerca su YouTube e download dell'audio con [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor); browser interno per NCS, Pixabay Music, Free Music Archive, ccMixter e Looperman (ogni download diventa una base); import da file, da link o da "Condividi" di qualsiasi app.
- **Registrazioni**: ascolto, volume base/voce, sync fine al millisecondo, export in M4A con base e voce insieme, salvataggio in Musica/Rap Studio e condivisione (WhatsApp ecc.) con i crediti della base nel messaggio.

## Licenze delle basi

Badge verde: fonte con licenza gratuita (NCS, Pixabay, FMA, ccMixter, Looperman), da usare seguendo la sua licenza (spesso basta il credito, che l'app aggiunge da sola).
Badge giallo: YouTube o web generico. Va bene per uso personale; per pubblicare compra la licenza dal produttore.
Scaricare da YouTube va contro i loro termini di servizio: è una scelta dell'utente.

## Sviluppo

```
cd rap-studio
gradle testDebugUnitTest assembleRelease          # serve Android SDK + NDK 27
g++ -O2 -std=c++17 -Iapp/src/main/cpp tests/dsp_test.cpp && ./a.out   # test del motore audio sul PC
```

- `app/src/main/cpp/dsp.h`: catena voce (YIN + pitch shifter, biquad, compressore, riverbero), C++ puro.
- `app/src/main/cpp/engine.cpp`: Oboe a bassa latenza, mix mono con la base, registrazione senza perdite.
- CI: `.github/workflows/rapstudio.yml` parte solo se cambia `rap-studio/` e pubblica la release `studio-v1.0.N`
  (`--latest=false`, così l'aggiornamento di Offtrack continua a vedere solo le sue).

Rap Studio usa NewPipeExtractor (GPLv3), Oboe e OkHttp (Apache 2.0).
