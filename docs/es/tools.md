# Llamadas a herramientas { #agentic-tools }

Agora puede permitir que un modelo llame a herramientas a través de múltiples pases de generación.

## Capacidades disponibles { #available-capabilities }

Dependiendo de la configuración, la compilación y el soporte del proveedor, las herramientas incluyen:

- búsqueda web
- generación de imágenes
- Memoria activa y guardada
- Búsqueda de conversación pasada
- MCP Servidores
- Automatización de tareas y bucles
- Remoto Conch/SSH Comandos, gestión de trabajos duraderos, operaciones de archivo y `file_view_image`
- La entorno aislado alpina F-Droid

## Uso del teléfono { #phone-use }

En Configuración → Herramientas → Uso del teléfono, **Máximo de capturas** El valor predeterminado es 5. El control deslizante ofrece de 1 a 16 imágenes, con **Sin límite** a la derecha de 16. Un límite numérico envía solo las imágenes más recientes de las herramientas de teléfono integradas; Ilimitado elimina ese límite de conteo. Los cambios se aplican a las nuevas generaciones. Ninguna opción elimina capturas de pantalla de la conversación o afecta a los archivos adjuntos de usuario, imágenes generadas o imágenes de otras herramientas.

## Preguntar al usuario { #ask-user }

Los ajustes de interacción controlan si el modelo puede hacerle una pregunta. Preguntas de bloqueo Espere su respuesta durante cinco minutos por defecto. El control deslizante de tiempo de espera tiene siete presets: 1, 2, 5, 10, 15, 30 y 60 minutos, y se guarda cuando lo sueltas. Un conjunto de preguntas comparte un tiempo de espera. Cuando caduca, se mantienen las respuestas presentadas y las otras preguntas devuelven sin respuesta. Las preguntas sin bloqueo siguen disponibles mientras el modelo continúa funcionando. Los cambios se aplican a las nuevas generaciones.

## Permisos y valores predeterminados { #permissions-and-defaults }

La búsqueda web, la memoria activa, la memoria guardada, el acceso a una conversación pasada y el permiso Global Shell están habilitados de forma predeterminada. Las llamadas de shell aún requieren un dispositivo configurado y su política de confirmación sigue siendo autorizada. Las herramientas de automatización están deshabilitadas de forma predeterminada. La disponibilidad de MCP se controla por servidor y por herramienta.

Las llamadas y resultados de herramientas se convierten en parte del protocolo de conversación y se pueden enviar al modelo seleccionado en las pasadas posteriores. Las herramientas externas reciben los argumentos necesarios para su llamada. Revise cada servidor y permiso antes de habilitarlo.

Las credenciales de generación de imágenes e inserción provienen de sus proveedores seleccionados; No son secretos de herramientas universales separados. Ver [MCP](mcp.md), [Automatización](automation.md), [Terminal remota (Conch)](shell.md) y [Privacidad y seguridad](privacy.md).
