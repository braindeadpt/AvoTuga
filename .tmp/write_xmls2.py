# -*- coding: utf-8 -*-
"""strings_home + strings_reminder in pt-PT, plus the clockWords fix in ReminderActivity."""
import io

def w(name, content):
    io.open('android/res/values/%s.xml' % name, 'w', encoding='utf-8', newline='').write(content)

w('strings_home', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Início and Mais coisas (G8), pt-PT. Every name starts with home_. -->
<resources>
    <!-- Tiles -->
    <string name="home_tile_lupa">LUPA</string>
    <string name="home_tile_more">MAIS COISAS</string>
    <string name="home_chip_playing">A DAR</string>

    <!-- Page 2 -->
    <string name="home_more_title">MAIS COISAS</string>
    <string name="home_more_spoken">Aqui tem mais coisas.</string>

    <!-- Faces -->
    <string name="home_face_call">Ligar a %1$s</string>
    <string name="home_no_faces_1">PEÇA À FAMÍLIA</string>
    <string name="home_no_faces_2">OS TELEMÓVEIS</string>
    <string name="home_no_faces_spoken">Peça à família que ponha os telemóveis.</string>

    <!-- Status slot -->
    <string name="home_slot_talking">A FALAR COM</string>
    <string name="home_slot_calling">A LIGAR A</string>
    <string name="home_slot_ringing">ESTÁ A LIGAR-LHE</string>
    <string name="home_slot_call_1">ESTÁ NUMA</string>
    <string name="home_slot_call_2">CHAMADA</string>
    <string name="home_call_elsewhere_spoken">Está a falar noutra aplicação, como o WhatsApp. Para voltar a essa chamada, toque no botão dela.</string>
    <string name="home_hidden_number">NÚMERO PRIVADO</string>
    <string name="home_notice_call">CHAMADA PERDIDA</string>
    <string name="home_notice_sms">MENSAGEM</string>
    <string name="home_notice_unknown">DESCONHECIDO</string>
    <string name="home_maintenance_1">A FAMÍLIA ESTÁ COM</string>
    <string name="home_maintenance_2">O TELEMÓVEL</string>
    <string name="home_maintenance_3">TOQUE AQUI NO FIM</string>
    <string name="home_maintenance_done_title">ESTÁ PRONTO</string>
    <string name="home_maintenance_done">O telemóvel voltou a estar como sempre.</string>

    <!-- URGÊNCIA -->
    <string name="home_urgent_nobody_title">NINGUÉM PARA LIGAR</string>
    <string name="home_urgent_nobody">Peça à família que ponha um número.</string>
    <string name="home_urgent_112">LIGAR PARA O 112</string>
    <string name="home_urgent_in_call">Já está numa chamada. Se precisar de ajuda, desligue e toque em Urgência outra vez.</string>
    <string name="home_urgent_in_other_call">Já está numa chamada noutra aplicação, como o WhatsApp. Se precisar de ajuda, desligue-a lá e toque em Urgência outra vez.</string>

    <!-- Messages and voice -->
    <string name="home_vishing_block">Agora não. Está numa chamada. Ninguém do banco lhe pede para entrar aqui por telefone.</string>
    <string name="home_app_missing">%1$s não está neste telemóvel. Avise a família.</string>
    <string name="home_whatsapp_name">WhatsApp</string>
    <string name="home_external_hint">Para voltar, toque no círculo de baixo.</string>
    <string name="home_radio_on">O rádio continua ligado. Para o desligar, toque em Rádio.</string>
    <string name="home_family_in_call">Agora não pode ser, está numa chamada.</string>
</resources>
''')

w('strings_reminder', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Os seus remédios (ReminderActivity), pt-PT. Every name starts with reminder_ (D19). -->
<resources>
    <!-- Title bar -->
    <string name="reminder_title">REMÉDIOS</string>
    <string name="reminder_title_fasting">JEJUM</string>

    <!-- Daily dose -->
    <string name="reminder_yes">SIM</string>
    <string name="reminder_yes_sub">já o tomei</string>
    <string name="reminder_later">AVISE-ME DEPOIS</string>
    <string name="reminder_later_sub">daqui a 15 minutos</string>
    <!-- Line under the name: the time of the dose in words with its contraction («Às nove menos
         um quarto»), so it fits one line at 360 dp. %1$s already carries à/às/ao. -->
    <string name="reminder_at_time">%1$s</string>

    <!-- Fasting variant (D18) -->
    <string name="reminder_fasting_name">HOJE, ANÁLISES EM JEJUM</string>
    <string name="reminder_fasting_howto">Água sim. Comida não.</string>
    <string name="reminder_fasting_ok">COMPREENDIDO</string>
    <string name="reminder_fasting_ok_sub">não como nada</string>

    <!-- Sheets after a key -->
    <string name="reminder_done_title">MUITO BEM, %1$s!</string>
    <string name="reminder_done_sentence">Já está apontado.</string>
    <string name="reminder_later_title">AVISO-O %1$s</string>

    <!-- The family menu's sample screen (not saved, armed or sent) -->
    <string name="reminder_demo_name">Comprimido da tensão</string>
    <string name="reminder_demo_howto">Um ao pequeno-almoço</string>

    <!-- TalkBack -->
    <string name="reminder_photo_described">Foto da caixa</string>

    <!-- Voice -->
    <string name="reminder_spoken_dose">%1$s, %2$s É a hora de %3$s.</string>
    <string name="reminder_spoken_done">Muito bem! Apontado.</string>
    <string name="reminder_spoken_later">Está bem, aviso-o daqui a quinze minutos.</string>
    <!-- The medicine as said in the voice line: «o comprimido da tensão», «o seu remédio: sintrom». -->
    <string name="reminder_dose_default">o seu remédio</string>
    <string name="reminder_dose_feminine">a %1$s</string>
    <string name="reminder_dose_named">o seu remédio: %1$s</string>
    <!-- A name that already starts with one of these words is said as it is. -->
    <string-array name="reminder_dose_articles">
        <item>a</item>
        <item>o</item>
        <item>as</item>
        <item>os</item>
        <item>um</item>
        <item>uma</item>
        <item>seu</item>
        <item>sua</item>
        <item>meu</item>
        <item>minha</item>
    </string-array>
    <!-- A name that starts with one of these words takes «a». -->
    <string-array name="reminder_dose_feminine_words">
        <item>pastilha</item>
        <item>medicina</item>
        <item>pomada</item>
        <item>creme</item>
        <item>injeção</item>
        <item>cápsula</item>
        <item>insulina</item>
        <item>vacina</item>
        <item>aspirina</item>
    </string-array>
    <string name="reminder_spoken_fasting">%1$s, hoje tem análises em jejum. Água sim. Comida não.</string>
</resources>
''')

# ReminderActivity: clockWords must strip verb+daypart and compose à/às/ao
p = 'android/src/pt/avotuga/os/ReminderActivity.java'
t = io.open(p, encoding='utf-8').read()
old = '''    static String clockWords(Calendar when) {
        String t = SpokenTime.time(when);
        int cut = t.indexOf(" de la ");
        if (cut < 0) cut = t.indexOf(" del ");
        return cut > 0 ? t.substring(0, cut) : t;
    }'''
new = '''    /** «são nove menos um quarto da manhã» → «às nove menos um quarto»: drops the verb and the
        part of the day, and picks the contraction — «à uma», «às cinco», «ao meio-dia». */
    static String clockWords(Calendar when) {
        String t = SpokenTime.time(when);
        String verb = t.startsWith("é") || t.startsWith("É") ? "é" : "são";
        int cut = t.indexOf(" da ");
        if (cut < 0) cut = t.indexOf(" do ");
        if (cut > 0) t = t.substring(0, cut);
        String rest = t.substring(t.indexOf(' ') + 1);
        String prep = rest.startsWith("meio-dia") ? "ao" : "é".equals(verb) ? "à" : "às";
        return prep + " " + rest;
    }'''
assert old in t, 'clockWords not found'
t = t.replace(old, new)
io.open(p, 'w', encoding='utf-8', newline='').write(t)
print('home+reminder xml written, clockWords fixed')
