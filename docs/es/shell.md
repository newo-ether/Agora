# Terminal remota (Conch) { #remote-shell }

Abra **Ajustes → Terminal** para configurar los dispositivos Conch o SSH utilizados por Agentic Tools. Dé a cada dispositivo un nombre único y seleccione Guardar para crearlo. Los nombres ignoran los espacios en blanco y el caso que rodean; `Local Sandbox` está reservado para la entorno aislado en el dispositivo. Los nombres duplicados no se pueden guardar. Dejar un nuevo editor sin guardar no crea ningún dispositivo.

## Conch { #conch }

Configure la URL del servidor, la clave API opcional y la política de confirmación de comandos. Con una clave API, Agora obtiene la clave pública firmada del servidor, obtiene una clave compartida efímera y envía solicitudes AES-GCM autenticadas. Con una clave en blanco, la carga útil de la aplicación es JSON simple y la confidencialidad del transporte depende de HTTPS.

Los comandos de primer plano se crean como trabajos de servidor duraderos y se esperan durante un período acotado. Si la espera caduca, el comando no se elimina ni se reproduce: Agora devuelve un `job_id` que se puede inspeccionar, esperar, detener y reconocer más tarde. Las herramientas de Conch también admiten lectura remota, escritura, edición, glob, grep y visualización de imágenes.

## Transferencias de archivos { #file-transfers }

`file_transfer` Copia un archivo binario o de texto normal entre dispositivos locales y Conch, entre dos dispositivos Conch o a otra ruta en el mismo dispositivo. Especifique `source_server`, `source_path`, `destination_server` y `destination_path` explícitamente. Los dispositivos SSH no son compatibles. El origen se retiene, el padre de destino ya debe existir y los archivos están limitados a 1 GiB.

Sobrescribir los valores predeterminados a falso. Agora verifica la fuente antes de cargarla, luego verifica el archivo de preparación de destino privado antes de publicarlo atómicamente. Los sistemas de archivos sin la operación de reemplazo o sin reemplazo atómico requerida fallan explícitamente. El resultado contiene nombres de servidores, rutas, recuento de bytes y ambos hashes SHA-256; Los bytes de archivo no ingresan el contexto del modelo. Se aplican las reglas de confirmación de destino existentes.

Conch Los dispositivos necesitan los puntos finales de transferencia; Un servidor anterior devuelve un error requerido por la actualización. Las respuestas de carga o confirmación perdidas se verifican a través del estado de transferencia y nunca se reproducen a ciegas. Si el estado no está disponible, inspeccione el destino antes de volver a intentarlo. La cancelación elimina la puesta en escena no publicada cuando se puede acceder; Una publicación completa sigue siendo un archivo completo. Conch caduca la puesta en escena abandonada después de 15 minutos de inactividad y limpia la puesta en escena registrada después de reiniciar. App Process Death puede dejar archivos temporales locales; Las transferencias no se reanudan a través de reinicios.

## SSH { #ssh }

Configure el host, el puerto y el nombre de usuario, luego elija Autenticación de contraseña o seleccione **Clave privada** y **Importar clave privada** para importar un archivo que no sea superior a 256 KIB. Para una clave cifrada, introduzca su frase de contraseña. Utilice **Verificar y fijar la clave del host** para revisar la huella digital del servidor, luego seleccione **Guardar** para almacenar el dispositivo y las credenciales. Una vez ancladas, las conexiones posteriores deben coincidir con esa clave de host. Las credenciales se almacenan cifradas en el dispositivo. Las exportaciones de configuración estructural excluyen contraseñas, claves privadas y contraseñas clave; Las copias de seguridad nativas `.agora` las incluyen solo con la opción de incluir secretos explícitos. El transporte directo de SSH está separado del proxy HTTP compartido de Agora.

## Confirmación { #confirmation }

Los comandos pueden requerir confirmación o siempre se permiten por servidor configurado. Trate ambos tipos de shell como capacidades de alta confianza: los permisos de la cuenta remota definen qué puede cambiar el modelo.

Ver [Llamadas a herramientas](tools.md), [Proxy de red](proxy.md) y [Privacidad y seguridad](privacy.md).
