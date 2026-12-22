# Sintonia SDR

<a href="https://pietromezzaroba.github.io/sintonia-sdr/"><img src="https://pietromezzaroba.github.io/sintonia-sdr/img/copertina.png" alt="Sintonia SDR: 144,800 MHz, un segnale APRS di prova forte e arancio" width="100%"></a>

**[Pagina del progetto](https://pietromezzaroba.github.io/sintonia-sdr/)** · **[Scarica l'APK](https://github.com/PietroMezzaroba/sintonia-sdr/releases/latest)**

App Android per ascoltare e decodificare segnali radio con una chiavetta RTL-SDR (anche Blog V4) sulla USB-C.

Non è scritta da zero. È una versione modificata di **RF Analyzer 2.3.1** di Dennis Mantz
([originale](https://github.com/demantz/RFAnalyzer), [suo README](README-RFAnalyzer.md)), che dà spettro, cascata,
audio e registrazione. I decoder vengono da **no-sdr** ([originale](https://github.com/gbozo/no-sdr)).
Di nuovo ci sono le schede *Decoder* e *Cerca*, il collegamento fra i due, il decoder RDS e la SSTV in FM.

## Cosa decodifica
ACARS, VDL2, HFDL · AIS, NAVTEX, meteofax, RTTY meteo · FT8, FT4, WSPR, JS8, APRS, packet, Morse, PSK31, RTTY, SSTV ·
RDS · sensori 433/868 MHz. Un decoder per volta, insieme all'audio. Gli aerei ADS-B li fa Aerei Radar.

## Dove sta il codice
- `decoders/`: libreria Rust. `src/{decoders,demod,dsp,config.rs,ws.rs}` da no-sdr 2.45.0 senza il server;
  `engine.rs`, `present.rs`, `rds.rs`, `jni_api.rs` scritti qui.
- `app/.../decoders/`: elenco dei modi con le frequenze (`DecoderMode.kt`) e decoder in corso (`Decoders.kt`).
- `app/.../ui/tabs/DecoderTab.kt`: la schermata.
- `app/.../ui/RFAnalyzerTheme.kt`: l'aspetto. Fondo nero e grigi; i colori sono solo la forza del segnale (`strengthColor`: viola
  debole, arancio forte), gli stessi in frequenza, spettro, cascata ed elenchi. Il rosso è solo per gli errori e la registrazione.
- `app/.../ui/composable/`: `SignalHeader.kt` (frequenza grande), `TabBar.kt` (barra delle schede), `SignalRow.kt` (righe a pillola).
- `Scheduler.kt` e `AnalyzerService.kt`: consegnano ai decoder e alla ricerca i campioni grezzi.
- `app/.../scan/`: la ricerca. `BandPlan.kt` (bande e canali italiani), `SignalFinder.kt` (trova i segnali in 55 ms di campioni),
  `Scanner.kt` (gira, regola il guadagno passo per passo, misura il ritardo dopo un salto); schermata in `ui/tabs/ScanTab.kt`.

## Compilare
Servono Rust con `rustup target add aarch64-linux-android`, NDK 28.2.13676358, JDK 17 e `uvx` (per il manuale).

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ./gradlew :app:assembleFossRelease
```

## Provare
```bash
cd decoders && export CARGO_TARGET_DIR=$PWD/target
cargo test --release --lib                 # i test di no-sdr
cargo build --release --examples
python3 tests-iq/make_signals.py /tmp/iq   # segnali con contenuto noto, fatti senza il codice dei decoder
python3 tests-iq/make_signals2.py /tmp/iq
python3 tests-iq/fake_sdr.py /tmp/iq        # chiavetta simulata su 127.0.0.1:12345 (rtl_tcp); sul telefono serve `adb reverse tcp:12345 tcp:12345`
target/release/examples/decode_iq /tmp/iq/aprs.cu8 2400000 144600000 aprs 144800000
target/release/examples/decode_iq /tmp/iq/ais.cu8 2400000 162000000 ais 162000000 live
```
AIS, VDL2 e HFDL danno i risultati a intervalli di tempo reale: usare `live`. Nelle versioni debug i comandi `adb`
sono descritti in `app/src/debug/.../DebugControlReceiver.kt` (`--es decode "APRS,0,144800000"`, `--es scan state`).
La chiavetta attaccata al Mac si può dare al telefono: `rtl_tcp -a 127.0.0.1 -p 12346 -s 2400000`, `adb reverse tcp:12346 tcp:12346`,
sorgente RTL-SDR con server esterno 127.0.0.1:12346. I test della ricerca leggono registrazioni vere se `SINTONIA_IQ` indica una cartella con `round.cu8` e `round.json`.

## Licenza
GPL versione 3 (`GPL-3.0.txt`): RF Analyzer è GPL 2 o successiva, no-sdr GPL 3 o successiva. Chi distribuisce l'app
deve dare anche questo codice.

Il carattere è Google Sans Flex, ridotto ai segni che servono, con licenza OFL (`LICENSES/GoogleSansFlex-OFL.txt`).
