# Lista de espera de AvôTuga

Algunas familias no quieren preparar el teléfono ellas mismas. Pueden apuntarse a una
lista de espera para comprar un teléfono ya preparado («móvil listo») o para **AvôTuga Plus**
(la cuota mensual), o para los dos. **Nadie paga nada** hasta que lo que han marcado
esté listo; entonces se les contacta (correo, llamada o WhatsApp, como prefieran)
para darles la información y ver si de verdad lo quieren. Cada persona deja su correo, su teléfono o los dos.

La web (`docs/index.html`, en https://htsecurity.github.io/movil-abuelos/) guarda cada persona
apuntada en una base de datos de Supabase. Ese formulario solo apunta al móvil listo (aviso `v2-2026-12`);
para apuntar también a Plus hace falta un formulario que mande qué le interesa a cada persona y el aviso `v3-2026-12`. La página `docs/admin/` te deja verlas, con estadísticas, correos y teléfonos.

Todo esto se configura una sola vez y es gratis.

## 1. Crea el proyecto de Supabase

1. Entra en [supabase.com](https://supabase.com) y crea un proyecto **nuevo** solo para
   la lista de espera (plan gratuito). Nunca uses el proyecto de la familia: su clave abre sus datos.
   Crea la cuenta de Supabase con el **mismo correo** con el que vas a entrar en `/admin/`:
   sin un servidor de correo propio, Supabase solo envía enlaces a los correos del equipo del proyecto.
2. En **Region** elige una de **Europa** (por ejemplo Frankfurt o París). Así los datos
   se quedan en la Unión Europea.
3. Guarda la contraseña de la base de datos en un sitio seguro. No hace falta para nada más.

## 2. Crea las tablas

1. En el proyecto, abre **SQL Editor** > **New query**.
2. Pega el contenido entero de [`waitlist.sql`](waitlist.sql) y pulsa **Run**.
   Se puede repetir sin miedo: no borra a nadie al ejecutarlo.
3. El script deja dos tareas de limpieza: cada hora borra los intentos de más de 24 horas y cada noche
   borra las altas de más de 12 meses (lo que promete el aviso de privacidad). Comprueba en
   **Integrations** > **Cron** que salen `avotuga-lista-intentos-24h` y `avotuga-lista-altas-12-meses`.
   Si no salen (al ejecutar el script habrá salido un aviso que explica por qué), borra a mano cada semana:

   ```sql
   delete from public.waitlist_attempts where at < now() - interval '24 hours';
   delete from public.waitlist where created_at < now() - interval '12 months';
   ```

   En el plan gratuito, Supabase puede pausar un proyecto que pasa días sin uso, y mientras está
   pausado no se borra nada: entra de vez en cuando.

## 3. Hazte administrador

En el mismo SQL Editor, ejecuta esta línea **con tu correo**:

```sql
insert into public.waitlist_admins (email) values (lower('tu-correo@ejemplo.com')) on conflict do nothing;
```

Solo los correos de esta tabla pueden ver la lista.

## 4. Crea tu usuario

1. Abre **Authentication** > **Users** > **Add user** > **Create new user**.
2. Pon el **mismo correo** del paso 3, una contraseña larga cualquiera (no la usarás) y deja
   marcado **Auto Confirm User**.
3. Abre **Authentication** > **Sign In / Providers** y **desactiva «Allow new users to sign up»**.
   Así nadie más puede crearse una cuenta con tu clave pública.

Para entrar en `/admin/` te llegará un enlace por correo. Aunque alguien consiguiera una cuenta,
la lista solo se enseña a correos de `waitlist_admins` que estén confirmados.

## 5. Dile a Supabase dónde está la página

En **Authentication** > **URL Configuration**:

- **Site URL**: `https://htsecurity.github.io/movil-abuelos/admin/`
- **Redirect URLs**: añade `https://htsecurity.github.io/movil-abuelos/admin/`

Así el enlace del correo te devuelve a la página de administración.

## 6. Conecta la web

1. En **Project Settings** > **API** (o **Connect**) copia:
   - la **Project URL** (`https://xxxx.supabase.co`)
   - la clave **publishable** (`sb_publishable_...`) o, si no aparece, la clave **anon**.
2. Rellena `docs/config.js`:

```js
window.AVOTUGA_WAITLIST = {
  supabaseUrl: "https://xxxx.supabase.co",
  supabaseKey: "sb_publishable_...",
  contactEmail: "correo-del-proyecto@ejemplo.com",
  repoUrl: "https://github.com/htsecurity/movil-abuelos"
};
```

`contactEmail` es el correo que verá la gente para pedir que se borren sus datos.

Mientras `config.js` esté vacío, la web dice «La lista de espera abre muy pronto» y no falla.

## Muy importante

- La clave **publishable / anon** es pública: puede ir en la web sin problema.
  Con ella solo se puede apuntar gente; no se puede leer la lista.
- **Nunca** pegues la clave **secret** (ni la antigua clave de servicio) en `config.js`,
  en GitHub ni en ningún otro sitio. Esa clave lo puede todo.

## Cómo funciona por dentro

- Una fila por correo y por teléfono. Si alguien se apunta dos veces, se queda lo primero que envió
  (así nadie puede cambiar los datos de otra persona). Si vuelve a apuntarse marcando algo que no tenía
  (por ejemplo, Plus además del móvil listo), su fila sigue igual y la petición se guarda aparte, con su fecha
  y la versión del aviso. En `/admin/` sale como «Pidió después». Cualquiera que sepa su correo o su
  teléfono podría pedirlo por ella, así que confírmalo cuando le escribas; si dice que no lo pidió, pulsa
  «Quitar» y su alta sigue igual. Solo se guarda con el aviso `v3-2026-12`, que es el que lo explica.
  Si el correo y el teléfono que escribe son de dos filas distintas, la petición sale en las dos.
  La web responde igual en todos los casos: nunca dice quién está apuntado.
- Freno contra abusos: cada persona puede intentarlo 10 veces cada 10 minutos, y entre todos 600.
  Se cuentan intentos, no altas, así que la respuesta nunca revela si alguien ya estaba apuntado.
  Para distinguir a una persona de otra se guarda una huella de su IP hecha con una sal secreta (nunca la IP).
  Quien tenga acceso a la base de datos podría llegar a la IP probándolas todas, así que es un dato
  seudonimizado: se borra al cabo de un día. Si alguien supera el límite, la web le pide probar más tarde.
- Un campo oculto detecta robots: sus envíos no se guardan.
- Los teléfonos se guardan en formato internacional: `600 111 222` queda como `+34600111222`.
  Los números de otros países hay que escribirlos con su prefijo (`+351…`).
- Cada alta guarda qué le interesa: `plus`, `movil_listo` o los dos. Si la web no lo manda
  (la versión anterior del formulario), cuenta como `movil_listo`. Para marcar Plus hace falta
  haber aceptado el aviso `v3-2026-12`, el primero que habla de Plus. En `/admin/` sale en la columna
  «Le interesa», en el gráfico «¿Qué les interesa?» y en el CSV.
- Se guarda cuándo aceptó cada persona el aviso de privacidad y qué versión del texto
  vio (`v3-2026-12` con la elección de Plus o móvil listo; `v2-2026-12`, solo el móvil listo;
  la `v1` era la versión con solo correo).
- Para borrar a alguien que lo pida, usa el botón de borrar en `/admin/`.
- Si alguien te pide por correo que le apuntes (la web lo ofrece mientras la lista está cerrada o si no ve
  el formulario), apúntale en el **SQL Editor** con lo que te haya dicho y borra después ese correo del buzón,
  como promete el aviso de privacidad:

  ```sql
  select public.join_waitlist(p_email => 'su-correo@ejemplo.com', p_interests => array['plus'],
                              p_consent => true, p_consent_version => 'v3-2026-12', p_source => 'correo');
  ```
- El CSV y las listas de correos o teléfonos que copies salen de la base de datos: la limpieza automática
  no los borra. Bórralos tú cuando hayas escrito a todos y, como mucho, a los 12 meses.
- Nadie confirma su correo ni su teléfono al apuntarse: el primer mensaje que les envíes debe
  preguntarles si siguen queriendo lo que marcaron (Plus, el móvil listo o los dos), y borra a quien no
  conteste o diga que no.
- Para escribir a varios a la vez: por correo, en «CCO» (copia oculta); por WhatsApp, uno a uno o con
  una lista de difusión, **nunca en un grupo**, porque en un grupo todos ven el número de los demás.
- Si ya habías ejecutado una versión anterior del script, vuelve a ejecutarlo entero: añade el
  teléfono, la columna de intereses y la tabla de lo que se pide después sin borrar a nadie (quien ya
  estaba queda como «Móvil listo»).
  También cambia la función `join_waitlist`, así que hazlo **antes** de publicar la web nueva.
- Borra la lista cuando hayas escrito a todos con la oferta. Aunque no lo hagas, la tarea de Cron borra
  cada alta a los 12 meses de la primera vez que se apuntó (es lo que promete el aviso de privacidad).
