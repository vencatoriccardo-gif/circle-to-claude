# Panda Lens

App Android: tieni premuto Home, cerchia qualcosa sullo schermo e chiedilo a Claude, a voce o scrivendo.

- **Senza chiave API** la parte cerchiata e la domanda si aprono nell'app Claude.
- **Con una chiave API** la risposta compare in un pannello sopra lo schermo.

## Installarla
1. In **Actions** apri l'ultima build riuscita e scarica **PandaLens-apk**.
2. Estrai lo zip e installa l'APK. Le versioni nuove si installano sopra la vecchia: la chiave di firma è sempre la stessa (`app/panda-lens.keystore`).
3. Apri Panda Lens e segui i tre passi: Accessibilità, assistente digitale, microfono.

## Privacy
- Lo schermo viene fotografato solo quando avvii tu l'app, e parte solo quello che cerchi.
- Il microfono è acceso solo dopo aver toccato **Parla**. La voce la trascrive la dettatura del telefono (di solito Google).
- La chiave API resta sul telefono. Non metterla mai in questo repository, che è pubblico.

## File principali
- `CircleAssistService.kt`: tasto Home (assistente digitale).
- `CircleService.kt`: servizio di accessibilità, fa lo screenshot.
- `OverlayHost.kt`: la finestra in cui compare il cerchio.
- `OverlayController.kt`, `SelectionView.kt`: cerchio, pannello e risposte.
- `VoiceInput.kt`, `VoiceWaveView.kt`: domande a voce.
- `ClaudeClient.kt`: chiamate all'API di Anthropic.
- `MainActivity.kt`: configurazione.
