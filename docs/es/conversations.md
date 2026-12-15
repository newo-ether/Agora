# Conversaciones { #conversations }

Agora almacena conversaciones como árboles de mensajes. Editar un mensaje anterior o regenerar una respuesta crea otra rama sin eliminar la otra rama.

## Crear y navegar { #create-and-navigate }

Use el cajón de conversación para crear, renombrar, buscar, anclar, archivar o eliminar conversaciones. Dentro de un chat, los controles de rama le permiten moverse entre las respuestas de los hermanos donde existen alternativas.

Desplácese para revelar los botones de la derecha. Las flechas del medio saltan entre tus propios mensajes. Abra **Más → Navegación por mensajes** para saltar a cualquier mensaje, incluida una respuesta. El destino se ilumina brevemente.

Para un mensaje inusualmente largo, **Leer mensaje completo** abre el mismo panel que presionar largamente la burbuja y elegir **Seleccionar texto**. Use Copiar allí para copiar el mensaje completo.

## Enviar y generar { #send-and-generate }

La barra inferior selecciona el modelo y muestra la ocupación del contexto estimada. Durante una generación normal, incluido Compact, el control de envío sigue el mismo estado de generación: se convierte en **Detener** cuando no hay ningún borrador o adjunto, y permanece **Enviar** cuando se puede poner en cola el contenido. El contenido en cola se envía automáticamente después de que finaliza la generación activa.

Las conversaciones largas usan el presupuesto y el comportamiento Compact configurado en **Ajustes → Contexto**. Consulte [Contexto](context.md).

## Títulos e indicaciones { #titles-and-prompts }

Los títulos de conversación se pueden generar automáticamente usando [Generación de títulos](title-generation.md). Una conversación puede heredar el [Instrucciones del sistema](system-prompts.md) predeterminado o seleccionar otro.

## Documentos adjuntos { #attachments }

Puede adjuntar imágenes, videos, archivos PDF y archivos compatibles en el campo de mensaje. Las capacidades del proveedor y los modelos de transcripción/generación habilitados determinan cómo se procesa cada archivo adjunto.

## Llamadas de voz { #voice-calls }

Use el botón de llamada de voz para una conversación de ida y vuelta. Durante la transcripción, puede seguir hablando. Si el reconocimiento aún está pendiente, Agora une la continuación al mismo turno. Cuando el asistente lee en voz alta, Agora busca una interrupción antes de enviar otro turno. Los auriculares pueden reducir el eco del altavoz.

## Sesiones remotas { #remote }

Conéctese a una computadora en ejecución [Filo](https://github.com/newo-ether/filo) para abrir una sesión de Codex o Claude compatible. **En línea** muestra que Agora puede llegar al servicio. Si una sesión solo permite el acceso al historial, puede leerla mientras el cliente original conserva el control.

- **Preguntar Al Usuario** Aparece encima del campo de mensaje. Elija una opción o escriba una respuesta. **Enviar** Presenta la respuesta y **Omitir** deja las preguntas sin respuesta. El botón seleccionado gira durante el envío. Una respuesta en la historia es de solo lectura.
- **Tareas** Muestra el plan estructurado del turno actual. **Objetivo** Muestra el objetivo del hilo. Toque cualquiera de las cápsulas para ver los detalles. Ver el objetivo solo es normal cuando el agente no suministró ningún plan. Una lista de verificación en texto sin formato permanece en la conversación.
- Si se admiten cargas, seleccione una foto o un archivo, o pegue una imagen en el campo de mensaje. Revise la vista previa antes de enviar. El archivo original va a la computadora.
- Para tarjetas de imagen generadas Codex, use Filo 0.5.1 o posterior y mantenga la imagen guardada en el equipo. Toque la imagen para ampliarla. Los detalles de la herramienta Claude PowerShell muestran el comando como código con su salida a continuación.
