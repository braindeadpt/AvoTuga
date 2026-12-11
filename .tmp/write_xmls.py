# -*- coding: utf-8 -*-
"""Writes pt-PT translations of the remaining elder-app strings XML files."""
import io

def w(name, content):
    io.open('android/res/values/%s.xml' % name, 'w', encoding='utf-8', newline='').write(content)

w('strings_family_photos', '''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <!-- FOTOS caption line 1 under a photo the family sent: the sender's name, at most 10 letters. -->
    <string name="photos_from_sender">Enviada por %1$s</string>
</resources>
''')

w('strings_notice', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Aviso screen and notice arrival (G3), pt-PT. Every name starts with notice_. -->
<resources>
    <string name="notice_title">AVISO</string>

    <!-- Card kickers -->
    <string name="notice_kicker_call">Ligou-lhe</string>
    <string name="notice_kicker_call_times">Ligou-lhe %1$d vezes</string>
    <string name="notice_kicker_sms">Mensagem de</string>
    <string name="notice_kicker_unknown">NÚMERO DESCONHECIDO</string>
    <string name="notice_hidden_number">NÚMERO PRIVADO</string>
    <string name="notice_unknown_warning">Se disser que é da família, desligue e ligue você a %1$s.</string>
    <string name="notice_unknown_warning_family">Se disser que é da família, desligue e ligue você à família.</string>
    <string name="notice_page">Página %1$d de %2$d</string>

    <!-- Keys -->
    <string name="notice_call_to">LIGAR A %1$s</string>
    <string name="notice_call_verb">LIGAR</string>
    <string name="notice_seen">JÁ VI</string>
    <string name="notice_dismissed">AVISO FECHADO</string>
    <string name="notice_call_busy">Agora não pode ser, está numa chamada.</string>

    <!-- Voice on arrival -->
    <string name="notice_arrival_call">%1$s ligou-lhe. Toque no cartão amarelo.</string>
    <string name="notice_arrival_sms">Tem uma mensagem de %1$s. Toque no cartão amarelo.</string>
    <string name="notice_arrival_unknown">Cuidado, é um número que não conhece. Toque no cartão amarelo.</string>

    <!-- Voice on the Aviso screen -->
    <string name="notice_read_call">%1$s ligou-lhe %2$s.</string>
    <string name="notice_read_call_times">%1$s ligou-lhe %2$d vezes. A última, %3$s.</string>
    <string name="notice_read_sms">Mensagem de %1$s, %2$s. Diz: %3$s</string>
    <string name="notice_read_unknown_call">Cuidado, é um número que não conhece. Ligou-lhe o %1$s, %2$s.</string>
    <string name="notice_read_hidden_call">Cuidado, é um número que não conhece. Ligou-lhe um número privado, %1$s.</string>
    <string name="notice_read_unknown_sms">Cuidado, é um número que não conhece. Diz: %1$s</string>
</resources>
''')

w('strings_kit', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Shared UI kit strings (pt-PT). Every name starts with kit_ so no screen group collides with them. -->
<resources>
    <string name="kit_home">VOLTAR AO INÍCIO</string>

    <!-- Pager -->
    <string name="kit_prev">ANTERIOR</string>
    <string name="kit_next">VER MAIS</string>
    <string name="kit_first_page_spoken">É a primeira.</string>
    <string name="kit_no_more_spoken">Não há mais.</string>
    <string name="kit_page_of">PÁGINA %1$d DE %2$d</string>
    <string name="kit_count_of">%1$d DE %2$d</string>

    <!-- Title bar: battery number and the spoken right block -->
    <string name="kit_battery_pct">%1$d %%</string>
    <string name="kit_you_are_in">Está em %1$s. %2$s</string>
    <string name="kit_battery_spoken">Ponha a carregar.</string>

    <!-- Title-bar takeovers: two lines each -->
    <string name="kit_takeover_call_1">VOLTAR À</string>
    <string name="kit_takeover_call_2">CHAMADA</string>
    <string name="kit_takeover_notice_1">TEM UM</string>
    <string name="kit_takeover_notice_2">AVISO</string>
    <string name="kit_takeover_battery_1">PONHA A</string>
    <string name="kit_takeover_battery_2">CARREGAR</string>

    <!-- Toggle states for TalkBack (Ui.setState) -->
    <string name="kit_state_on">ligado</string>
    <string name="kit_state_off">desligado</string>

    <!-- Sheets -->
    <string name="kit_retry">TENTAR OUTRA VEZ</string>
    <string name="kit_countdown_lead">VOU LIGAR A</string>
    <string name="kit_countdown_hint">Se não quiser, toque no botão vermelho.</string>
    <string name="kit_countdown_cancel">NÃO LIGAR</string>
    <string name="kit_countdown_spoken">Vou ligar a %1$s. Se não quiser, toque no botão vermelho.</string>
    <string name="kit_countdown_cancel_spoken">Está bem, não ligo.</string>
</resources>
''')

w('strings_camera', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Fotos, Câmara and Lupa (pt-PT). Names start with photos_, camera_ or lupa_. -->
<resources>
    <!-- Fotos -->
    <string name="photos_title">FOTOS</string>
    <string name="photos_charging">A CARREGAR</string>
    <string name="photos_from_family">Enviada pela família</string>
    <string name="photos_own">Foto que tirou</string>
    <!-- «terça 8 · foto 3 de 12» -->
    <string name="photos_when_count">%1$s · foto %2$d de %3$d</string>
    <string name="photos_empty_title">AINDA NÃO HÁ FOTOS</string>
    <string name="photos_empty_sentence">A família vai enviá-las para aqui.</string>
    <string name="photos_slideshow_spoken">Está a carregar. Vou mostrar-lhe as fotos da família.</string>
    <string name="photos_no_more_spoken">Não há mais fotos.</string>

    <!-- Câmara -->
    <string name="camera_title">CÂMARA</string>
    <string name="camera_shoot">TIRAR FOTO</string>
    <string name="camera_saved">FOTO GUARDADA</string>
    <string name="camera_saved_spoken">Foto guardada. Está nas Fotos.</string>
    <string name="camera_blank_title">NÃO SE VÊ NADA</string>
    <string name="camera_blank_sentence">Tire o dedo da câmara e tente outra vez.</string>
    <string name="camera_blank_spoken">Não se vê nada. Tire o dedo da câmara e tente outra vez.</string>
    <string name="camera_save_failed_title">NÃO FOI POSSÍVEL GUARDAR</string>
    <string name="camera_save_failed_sentence">Avise a família.</string>
    <string name="camera_no_camera_title">A CÂMARA NÃO RESPONDE</string>
    <string name="camera_no_camera_sentence">Volte ao início e tente outra vez.</string>

    <!-- Lupa -->
    <string name="lupa_title">LUPA</string>
    <string name="lupa_more">MAIS</string>
    <string name="lupa_smaller">PEQUENO</string>
    <string name="lupa_bigger">GRANDE</string>
    <string name="lupa_still">PARADA</string>
    <string name="lupa_live">SEGUIR</string>
    <string name="lupa_still_chip">IMAGEM PARADA</string>
    <!-- «×3» -->
    <string name="lupa_zoom_chip">×%1$d</string>
    <string name="lupa_zoom_described">Ampliação de %1$d</string>
    <string name="lupa_read">LER EM VOZ ALTA</string>
    <string name="lupa_open_spoken">Aproxime o telemóvel das letras. Toque em Parada para a imagem não se mexer.</string>
    <string name="lupa_biggest_spoken">Já está no maior tamanho possível.</string>
    <string name="lupa_smallest_spoken">Já está no menor tamanho possível.</string>
</resources>
''')

w('strings_dialer', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Ligar (the list) and Marcar (the keypad), pt-PT. Every name starts with dialer_. -->
<resources>
    <!-- Titles -->
    <string name="dialer_title_list">LIGAR</string>
    <string name="dialer_title_keypad">MARCAR</string>

    <!-- The list -->
    <string name="dialer_card_call">LIGAR</string>
    <string name="dialer_card_description">Ligar a %1$s</string>
    <string name="dialer_dial_number">MARCAR UM NÚMERO</string>
    <string name="dialer_no_numbers">A FAMÍLIA AINDA NÃO PÔS NÚMEROS</string>
    <string name="dialer_no_numbers_spoken">A família ainda não pôs números.</string>
    <string name="dialer_calling_spoken">A ligar a %1$s.</string>

    <!-- The keypad -->
    <string name="dialer_delete">APAGAR</string>
    <string name="dialer_call_now">LIGAR AGORA</string>
    <string name="dialer_back_to_list">VOLTAR À LISTA</string>
    <string name="dialer_display_empty_description">Ainda não marcou nenhum número</string>
    <string name="dialer_missing_digits_spoken">Faltam números.</string>
    <string name="dialer_nothing_to_delete_spoken">Não há números.</string>
    <string name="dialer_foreign_spoken">É um número do estrangeiro.</string>
    <string name="dialer_readback_spoken">Ligo para o %1$s.</string>
    <string name="dialer_code_refused_spoken">Esse código não o marco. Se precisar, peça à família.</string>
    <string name="dialer_in_call_spoken">Já está numa chamada.</string>
    <string name="dialer_call_failed_spoken">Não consegui ligar.</string>

    <!-- Each key as the voice says it -->
    <string-array name="dialer_digit_names">
        <item>zero</item>
        <item>um</item>
        <item>dois</item>
        <item>três</item>
        <item>quatro</item>
        <item>cinco</item>
        <item>seis</item>
        <item>sete</item>
        <item>oito</item>
        <item>nove</item>
    </string-array>
    <string name="dialer_star_spoken">asterisco</string>
    <string name="dialer_hash_spoken">cardinal</string>
    <string name="dialer_plus_spoken">mais</string>
</resources>
''')

w('strings_call', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Call screen (InCallActivity) and caller announcements, pt-PT. -->
<resources>
    <!-- Status line at the top -->
    <string name="call_ringing">ESTÁ A LIGAR-LHE</string>
    <string name="call_dialing">A LIGAR A</string>
    <string name="call_dialing_hint">Espere que atenda…</string>
    <string name="call_active">A FALAR COM</string>
    <string name="call_holding">CHAMADA EM ESPERA</string>
    <string name="call_emergency">EMERGÊNCIAS</string>
    <string name="call_emergency_hint">Diga onde está.</string>
    <string name="call_hidden_number">NÚMERO PRIVADO</string>

    <!-- Unknown incoming caller card; the secret word itself is never printed -->
    <string name="call_warn_title">NÚMERO DESCONHECIDO</string>
    <string name="call_warn_secret">Peça a palavra secreta.</string>
    <string name="call_warn_bank">Ninguém do banco pede códigos.</string>
    <string name="call_warn_abroad">É um número do estrangeiro.</string>

    <!-- Keys -->
    <string name="call_answer">ATENDER</string>
    <string name="call_decline">NÃO ATENDER</string>
    <string name="call_connecting">A LIGAR…</string>
    <string name="call_speaker">ALTIFALANTE</string>
    <string name="call_keypad">NÚMEROS</string>
    <string name="call_hangup">DESLIGAR</string>

    <!-- End cards: %1$s is the contact's name in capitals -->
    <string name="call_end_local">CHAMADA TERMINADA</string>
    <string name="call_end_remote_named">%1$s DESLIGOU</string>
    <string name="call_end_remote">DESLIGOU</string>
    <string name="call_end_no_answer_named">%1$s NÃO ATENDE</string>
    <string name="call_end_no_answer">NÃO ATENDE</string>
    <string name="call_end_busy_named">%1$s ESTÁ OCUPADO</string>
    <string name="call_end_busy">ESTÁ OCUPADO</string>
    <string name="call_end_failed">NÃO FOI POSSÍVEL LIGAR</string>

    <!-- Voice: %1$s is the contact's name as saved -->
    <string name="call_announce_named">%1$s está a ligar-lhe.</string>
    <string name="call_announce_unknown">Está a ligar-lhe um número que não conhece.</string>
    <string name="call_said_local">Chamada terminada.</string>
    <string name="call_said_remote_named">%1$s desligou.</string>
    <string name="call_said_remote">Desligou.</string>
    <string name="call_said_no_answer_named">%1$s não atende. Pode tentar outra vez.</string>
    <string name="call_said_no_answer">Não atende. Pode tentar outra vez.</string>
    <string name="call_said_busy_named">%1$s está ocupado. Pode tentar outra vez.</string>
    <string name="call_said_busy">Está ocupado. Pode tentar outra vez.</string>
    <string name="call_said_failed">Não foi possível ligar. Veja se há rede e tente outra vez.</string>
</resources>
''')

w('strings_ask', '''<?xml version="1.0" encoding="utf-8"?>
<!-- Preguntar and the family web tile (WebButtonActivity), G10, pt-PT.
     Every name starts with ask_ or web_. -->
<resources>
    <!-- Keys -->
    <string name="ask_talk">TOQUE E FALE</string>
    <string name="ask_q_weather">O TEMPO</string>
    <string name="ask_q_news">NOTÍCIAS</string>
    <string name="ask_q_day">QUE DIA É</string>
    <string name="ask_q_help_1">O QUE POSSO</string>
    <string name="ask_q_help_2">PEDIR-LHE</string>
    <string name="ask_q_help_spoken">O que posso pedir-lhe</string>
    <string name="ask_light_off">DESLIGAR A LUZ</string>
    <string name="ask_call_to">LIGAR A %1$s</string>
    <string name="ask_call_verb">LIGAR</string>
    <string name="ask_call_112">LIGAR PARA O 112</string>

    <!-- The answer card -->
    <string name="ask_kicker">EU RESPONDO</string>
    <string name="ask_page">Página %1$d de %2$d</string>
    <string name="ask_degrees">%1$d°</string>
    <string name="ask_greeting">Olá, %1$s. Toque no botão verde e pergunte-me o que quiser.</string>
    <string name="ask_greeting_no_name">Olá. Toque no botão verde e pergunte-me o que quiser.</string>
    <string name="ask_listening">Estou a ouvi-lo… toque no botão verde quando acabar.</string>
    <string name="ask_thinking">A pensar…</string>
    <string name="ask_thinking_spoken">Estou a pensar. Espere um momento.</string>
    <string name="ask_not_heard">Não o ouvi bem. Toque no botão verde e diga-me outra vez.</string>
    <string name="ask_no_mic">Agora não consigo ouvi-lo. Toque num dos botões de baixo e eu conto-lhe.</string>
    <string name="ask_offline">Agora não há internet. Tente daqui a pouco.</string>
    <string name="ask_confused">Desculpe, baralhei-me. Peça-me outra vez.</string>
    <string name="ask_call_tap">Se quiser ligar, toque no botão verde.</string>
    <string name="ask_in_call">Agora não. Está numa chamada.</string>
    <string name="ask_light_is_off">Lanterna desligada.</string>

    <!-- Family web tile -->
    <string name="web_default_title">INTERNET</string>
    <string name="web_offline_1">ESTA PÁGINA</string>
    <string name="web_offline_2">NÃO ABRE</string>
    <string name="web_offline_s1">Veja se há wifi</string>
    <string name="web_offline_s2">e tente outra vez.</string>
    <string name="web_bad_link_1">ESTA LIGAÇÃO</string>
    <string name="web_bad_link_2">NÃO ABRE</string>
    <string name="web_bad_link_s1">Avise a família</string>
    <string name="web_bad_link_s2">para a arranjar.</string>
</resources>
''')

print('7 xml files written')
