import Foundation

/// User-facing text of photo sync (es-ES). The iPhone says «este iPhone» where Android says
/// «este móvil».
enum PhotoCopy {
    // Estado card «Fotos para o telemóvel»
    static let cardTitle = "Fotos para o telemóvel"
    static let cardBody = "Aparecem no álbum FOTOS e, enquanto o telemóvel carrega, como moldura digital."
    static func counter(_ n: Int) -> String {
        n == 0 ? "Ainda não lhe enviaste fotos." : "\(n) de \(PhotoRules.capAlbumRows) fotos no álbum"
    }
    static func sending(_ n: Int) -> String { n == 1 ? "Enviando 1 foto…" : "Enviando \(n) fotos…" }
    static func waiting(_ n: Int) -> String {
        n == 1 ? "1 foto à espera de ligação. É enviada sozinha." : "\(n) fotos à espera de ligação. São enviadas sozinhas."
    }
    static let send = "Enviar fotos"
    static let seeAndRemove = "Ver e tirar"
    static func backfill(_ n: Int) -> String {
        n == 1 ? "Tens 1 foto de uma cara ou de uma caixa guardada só neste iPhone."
            : "Tens \(n) fotos de caras ou caixas guardadas só neste iPhone."
    }
    static func backfillButton(_ n: Int) -> String { n == 1 ? "Enviá-la para o telemóvel" : "Enviá-las para o telemóvel" }
    static let albumFull = "O álbum já tem \(PhotoRules.capAlbumRows) fotos. Tira alguma para enviares mais."
    static let notReady = "A nuvem ainda não está preparada para fotos."
    static let noCloud = "Liga a nuvem para lhe enviares fotos."
    static let hint = "Vê-as da mais nova para a mais antiga. Sem wifi, cada foto gasta no telemóvel cerca de meio mega de dados."
    static let privacy = "As fotos viajam sem a localização nem os dados da câmara e ficam guardadas na vossa nuvem familiar. Envia só fotos de pessoas que concordem."

    // Signature
    static let signatureField = "Tu nombre en las fotos"
    static let signaturePlaceholder = "Por exemplo, Maria"
    static func signatureHelp(_ name: String) -> String {
        name.isEmpty
            ? "Si lo dejas vacío pondrá «Te la mandó tu familia»."
            : "Máximo de \(PhotoRules.senderMax) letras. No telemóvel fica «Enviada por \(name)»."
    }
    static let askNameTitle = "Com que nome as envias?"
    static let askNameGo = "Seguir"
    static let askNameNone = "Sin nombre"

    // Sheet «Su álbum de fotos»
    static let sheetTitle = "Su álbum de fotos"
    static let tilePreparing = "Preparando…"
    static let tileSending = "Enviando…"
    static let tileWaiting = "Esperando conexión"
    static let tileSent = "Enviada"
    static let tileFailed = "Não foi possível enviar. Toca para tentar outra vez."
    static let removeTitle = "Tirar esta foto do telemóvel?"
    static let removeMessage = "Desaparece do álbum da próxima vez que o telemóvel se ligar."
    static let remove = "Tirar"
    static let cancel = "Cancelar"
    static let toastSent = "Fotos enviadas para o telemóvel."
    static let toastRemoved = "Foto quitada."
    static let toastRemoveOffline = "Sem ligação. É tirada sozinha quando voltar."
    static let refusedBlank = "Esta foto está quase preta. O telemóvel não a mostraria."
    static let refusedUnreadable = "No se pudo abrir esa foto."
    static let refusedTooBig = "La foto es demasiado grande."

    static func refusal(_ failure: PhotoEncoder.Failure) -> String {
        switch failure {
        case .blank: return refusedBlank
        case .unreadable: return refusedUnreadable
        case .tooBig: return refusedTooBig
        }
    }

    // Contact and medicine editors
    static let removePhoto = "Tirar foto"
    static let sendIt = "Enviá-la para o telemóvel"
    static let retry = "Reintentar"

    static func removeFaceTitle(_ name: String) -> String { "Tirar a foto de \(name)?" }
    static func removeFaceMessage(hasDrawing: Bool) -> String {
        hasDrawing ? "No telemóvel volta a aparecer o desenho." : "No telemóvel voltam a aparecer as iniciais."
    }
    static let removeBoxTitle = "Tirar a foto da caixa?"
    static let removeBoxMessage = "O telemóvel deixará de a mostrar."
    static let boxFooter = "A foto da caixa é enviada para o telemóvel e aparece na hora de a tomar. A tua voz fica neste iPhone: ainda não é enviada, lá ele ouve a voz do telemóvel."

    /// The status line under a face (`box` false) or a medicine box photo (`box` true).
    static func note(_ note: PhotoNote, box: Bool) -> String? {
        let photo = box ? "la foto de la caja" : "la foto"
        let startPhoto = box ? "La foto de la caja" : "La foto"
        switch note {
        case .none:
            return nil
        case .pickedNotSaved:
            return box
                ? "Ao guardar, a foto da caixa é enviada para o telemóvel."
                : "Ao guardar, a foto é enviada para o telemóvel e aparece no botão de chamada e na lista."
        case .sending:
            return "A enviar \(photo) para o telemóvel…"
        case .offline:
            return "Sem ligação. \(startPhoto) é enviada sozinha quando voltar."
        case .done(let notSeen):
            let sent = box ? "Foto da caixa enviada para o telemóvel." : "Foto enviada para o telemóvel."
            return notSeen ? sent + " Vai vê-la quando o telemóvel se ligar." : sent
        case .localOnly:
            return box ? "Esta foto da caixa só está neste iPhone." : "Esta foto só está neste iPhone."
        case .noCloud:
            return "\(startPhoto) fica neste iPhone. Quando ligares a nuvem, podes enviá-la para o telemóvel."
        case .failed(let reason):
            return "Não foi possível enviar \(photo): \(reason)."
        }
    }
}
