# Privacidad y seguridad { #privacy-security }

Agora es un cliente BYOK. No opera un relé para finalizaciones de chat: las solicitudes van desde su dispositivo al proveedor, servidor de modelo o punto final de herramienta que configure.

## Datos almacenados en el dispositivo { #data-stored-on-the-device }

Las conversaciones, los árboles de mensajes, las tareas, los bucles, las memorias, las solicitudes, los archivos adjuntos y los medios de herramientas se almacenan en bases de datos/archivos administrados por Agora. La configuración ordinaria usa las preferencias de Android. Las configuraciones secretas normalmente usan un sobre AES-256-GCM respaldado por el almacén de claves de Android; El texto sin formato heredado sigue siendo legible y el fracaso del cifrado almacena deliberadamente el texto sin formato en lugar de perder el valor.

Al eliminar los datos de la aplicación o desinstalar la aplicación, se eliminan los datos administrados por la aplicación a menos que se conserve la copia de seguridad de Android o un archivo exportado.

## Cuando los datos salen del dispositivo { #when-data-leaves-the-device }

Solo las características que utiliza crean su tráfico correspondiente:

- Las solicitudes de chat, título, transcripción, imagen e incrustación van a su modelo/proveedor seleccionado
- Las consultas web van al proveedor de búsqueda seleccionado
- Las llamadas MCP van a los servidores MCP habilitados
- Las operaciones de Conch o SSH van a dispositivos configurados
- Remote envía solicitudes, respuestas y cargas seleccionadas a la computadora Filo configurada y recibe el historial y las imágenes solicitadas
- La cuenta de OpenAI y ChatGPT reciben el ID de conversación como una clave de caché de aviso. Los puntos de enlace de OpenAI personalizados lo reciben cuando se habilita el almacenamiento en caché
- Actualizar verificaciones Recuperar metadatos de lanzamiento al inicio de la aplicación, como máximo una vez al día
- El formulario de calificación opcional envía solo la calificación, el nombre, el correo electrónico y el comentario que envía a `https://newoether.com/api/rating`
- Después de un accidente, se almacena un informe localmente; En el próximo lanzamiento, puede enviar explícitamente su seguimiento de pila, la versión de la aplicación/Android, el fabricante/modelo del dispositivo, la marca de tiempo y las etiquetas de diagnóstico limitadas a `https://newoether.com/crash`

Los informes de bloqueo nunca se cargan automáticamente y no contienen texto de conversación, credenciales ni identificadores de dispositivo. Agora no tiene una ruta general de análisis/telemetría.

## Copias de seguridad y secretos { #backups-and-secrets }

Una exportación `.agora` es un archivo zip. Si incluye explícitamente claves/secretos de API, esos valores no están cifrados dentro del archivo. Mantenga ese archivo privado y elimine las copias que ya no necesita.

## Proxy y transporte { #proxy-and-transport }

El proxy de red configurado cubre el tráfico de clientes HTTP compartido, no SSH directo, la inferencia en el dispositivo o la red de procesos de espacio aislado. TLS y Endpoint Trust siguen siendo importantes. El cifrado de capa de aplicación de Conch requiere una clave API; Blank-Key Conch utiliza JSON simple y se basa en HTTPS para la confidencialidad del transporte.

Revise las URL de los puntos finales, los certificados de servidor, los términos del proveedor y los permisos de la herramienta antes de enviar contenido confidencial.
