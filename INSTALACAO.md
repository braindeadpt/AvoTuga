# Instalação em dispositivo real (validado em Samsung Galaxy A10, Android 11)

Notas de campo da primeira instalação em hardware real (dezembro 2025), que o guia
principal (feito em emulador) não cobre. Lê o [README.pt.md](README.pt.md) primeiro;
isto é o complemento pt-PT para telemóveis reais.

## 1. Compilar e instalar

```sh
cd android && ./build.sh          # gera avotuga.apk assinado com android/keystore/
cd familia-android && ./build.sh  # gera familia.apk
adb -s <serial> install -r android/avotuga.apk
adb -s <serial> install -r familia-android/familia.apk
```

## 2. Permissões (obrigatório sem modo kiosk)

A app assume que é «dona do dispositivo» (device owner) e nesse modo as permissões
são auto-concedidas. **Num sideload normal não há diálogos de permissão** — sem este
passo o microfone não funciona e os contactos não aparecem:

```sh
adb -s <serial> shell pm grant pt.avotuga.os android.permission.RECORD_AUDIO
adb -s <serial> shell pm grant pt.avotuga.os android.permission.CALL_PHONE
adb -s <serial> shell pm grant pt.avotuga.os android.permission.READ_CONTACTS
adb -s <serial> shell pm grant pt.avotuga.os android.permission.READ_CALL_LOG
adb -s <serial> shell pm grant pt.avotuga.os android.permission.ACCESS_FINE_LOCATION
```

## 3. A voz (o passo que ninguém esperava)

O assistente precisa de DUAS peças separadas, que se instalam em sítios diferentes:

### 3a. Reconhecimento de voz (o telemóvel ouvir) — STT

Num Samsung sem conta Google, o reconhecimento pt-PT veio da **Galaxy Store**:
atualizar/instalar o «sistema de voz» Samsung (Samsung voice input) e o pacote de
língua portuguesa. Sem isto o botão verde não entende nada.

### 3b. Voz falada (o telemóvel falar) — TTS

Sintoma: o assistente responde em texto mas nunca fala; no logcat aparece
`TextToSpeech: speak failed: not bound to TTS engine`.

Causa: o telemóvel não tinha motor de voz padrão definido
(`settings get secure tts_default_engine` devolve `null`).

1. Na **Galaxy Store**, instalar o pacote de voz **português (Portugal)** do
   motor Samsung — aparece no sistema como `com.samsung.SMT.lang_pt_pt_f00`.
2. Definir o motor Samsung como padrão:

```sh
adb -s <serial> shell settings put secure tts_default_engine com.samsung.SMT
```

(O motor Google `com.google.android.tts` também existia no aparelho mas sem voz
pt-PT descarregada; a voz Samsung instalada é garantida.)

3. Reiniciar a app (`adb shell am force-stop pt.avotuga.os`) — o TTS é ligado
   no arranque e fica em cache no processo.

## 4. Verificação rápida

- PERGUNTAR → «Que horas são?» — deve responder em voz alta pt-PT
- «Que dia é hoje?», «Notícias» — idem
- O aviso «PEÇA À FAMÍLIA OS TELEMÓVEIS» no ecrã inicial **não navega**: tocar
  nele apenas fala a frase em voz alta (é assim por design)

## 5. Limitações sem modo kiosk (sideload)

- As activities não são *exported* — não se conseguem abrir por `am start` (normal)
- O assistente pode ouvir mas a sincronização família↔telemóvel exige o backend
- O anti-desconfiguração real (bloqueio de definições, modo avião, desinstalação)
  só existe com device owner — ver o passo seguinte no README principal

## 6. Depois do factory reset (modo kiosk)

Todo o passo 3 tem de ser repetido — o reset apaga os pacotes de voz e a seleção
do motor. A ordem prática: repor de fábrica → ligar à rede → Galaxy Store (voz
pt-PT) → cabo USB → build+install+permissões → `dpm set-device-owner` → TTS engine.
