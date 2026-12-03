# Ditado por voz no composer

Botão microfone ao lado do `+` no composer do chat (`ui/Composer.kt` + `ui/DictationBox.kt`).

## UX
- Tocar no mic abre a caixa de gravação: onda de nível (RMS do reconhecedor) e texto parcial ao vivo.
- **X**: para na hora, descarta o texto não inserido e libera o microfone.
- **Pausa** (ou tocar no mic de novo): para e insere o texto reconhecido na textarea, **no cursor**, sem enviar.
  Tocar no mic de novo continua acrescentando a partir do cursor.
- **Enviar**: insere o que foi reconhecido e envia a mensagem.
- Chip de idioma (pt-BR, pt-PT, en-US, es-ES) — salvo em `SharedPreferences("dictation")`.
- Permissão `RECORD_AUDIO` pedida com explicação na própria caixa. Sair da tela/app em segundo plano (ON_STOP)
  pausa e insere o texto. Háptico ao iniciar/pausar; o teclado fecha ao gravar e o foco volta à textarea ao pausar.

## Arquitetura (`voice/dictation/`)
- `DictationEngine`: `SpeechRecognizer` contínuo. Prefere `createOnDeviceSpeechRecognizer` (Android 13+,
  sem rede, baixa latência, parciais em tempo real) e cai para o reconhecedor do sistema (`SpeechRecognizers.create`,
  Google de preferência) se o on-device não existir ou falhar (idioma sem modelo, CLIENT, rede). Intent com
  `EXTRA_PARTIAL_RESULTS`, `EXTRA_LANGUAGE`, silêncios longos e `ENABLE_FORMATTING=quality` (pontuação do motor, 13+).
  A cada fim de segmento entrega o texto final e reabre a escuta — pausas curtas não cortam o ditado.
- `Dictation` (estado puro CLOSED/RECORDING/PAUSED, segmentos finais + parcial) e `DictationSegments.join`
  (junção sem duplicar sobreposições de ≥ 2 palavras).
- `DictationText`: pontuação falada ("vírgula", "ponto final", "nova linha"…), correções comuns (WhatsApp, e-mail,
  Fluwy, Pix), maiúsculas, ponto/interrogação final e inserção no cursor.
- `DictationErrors`: NO_MATCH/SPEECH_TIMEOUT reiniciam (30 s de silêncio total pausam); BUSY/CLIENT/rede recriam
  com backoff até 3 vezes; falha do on-device troca para o sistema; AUDIO/permissão param. O parcial em curso é
  sempre salvo antes. Erros vão ao diagnóstico (`ErrorLog`, fonte `ditado`) só com código e motor — nunca áudio/texto.

## Máquina de estados (`DictationMachine`)
Um único `SpeechRecognizer` por gravação, na main thread. Cada tentativa termina em exatamente um onResults/onError;
callbacks repetidos/atrasados são ignorados (evita duplicar texto). Reinício só depois desse fim: 250 ms após
resultados, 400 ms após silêncio; BUSY cancela e espera 800 ms (recria só se repetir); reabrir logo após destruir
espera 400 ms. Google (`googlequicksearchbox`, depois `tts`) é preferido (`SpeechRecognizers.createForDictation`).
Silêncios de fim de fala: 5 s/4 s. Os streams de notificação/sistema/mídia ficam mudos durante o reinício (beep) e
voltam ao ficar pronto ou ao parar. Testes: `DictationMachineTest`.

## Por que não Whisper
O app não embute Whisper (ele só foi usado no laboratório de voz, `tools/voice_lab3`). whisper.cpp exigiria JNI/NDK,
modelo de 40–150 MB e não dá parciais em tempo real com boa precisão em pt-BR no tiny/base; o reconhecedor on-device
do Android usa modelos maiores e acelerados, sem custo de APK. Captura própria com `AudioRecord`/NoiseSuppressor não é
possível em paralelo: o `SpeechRecognizer` é dono do microfone (o próprio motor já aplica supressão de ruído/AGC).

Testes: `app/src/test/java/dev/fluwy/app/voice/DictationTest.kt`.
