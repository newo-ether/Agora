# Contexto { #context }

La configuración de contexto controla cuánto historial de conversación está disponible para cada generación y qué hace Agora cuando ese historial se acerca al presupuesto de tokens configurado.

## Ventana de contexto { #context-window }

**Ventana de contexto predeterminada** es un presupuesto de token, no un recuento de mensajes. Los presets disponibles varían de **4K** a **1M** tokens; El valor predeterminado es **32K**.

El presupuesto incluye la solicitud de proveedor-visible: instrucciones del sistema, definiciones de herramientas habilitadas, texto adjunto o transcripción de imágenes almacenadas y la rama de conversación seleccionada. Agora estima esos costos a nivel local, luego mantiene los mensajes completos más recientes que encajan. Una ronda de llamada a la herramienta completa nunca se divide.

El indicador de contexto en la barra inferior de chat muestra el uso estimado. La estimación puede diferir de la contabilidad final de tokens del proveedor porque los tokenizadores y el formato del lado del proveedor varían.

Una conversación puede anular la ventana de contexto predeterminada desde su configuración avanzada.

## Visualizar el despliegue de contexto { #visualize-context-roll-out }

Habilite **Visualizar el despliegue del contexto** para atenuar los mensajes que están fuera de la ventana actual-visible del proveedor. Los mensajes permanecen en la conversación y pueden volver a ser visibles para el modelo después de cambiar de sucursal o aumentar el presupuesto.

## Contexto Compact { #context-compact }

Contexto Compact Resume el contexto más antiguo en una cápsula duradera Compact mientras se mantienen los mensajes recientes textualmente. Los mensajes originales no se eliminan.

- **Compactación automática** Comienza antes de que un envío desborde el presupuesto activo.
- **Modelo de compactación** Elige un modelo habilitado dedicado. Déjalo en el modelo actual para seguir la conversación.
- **Mensajes recientes que se conservarán** Conserva de 0 a 20 mensajes recientes textualmente después del límite Compact.
- **Instrucción de compactación** Controla las instrucciones de resumen.

También puede abrir el indicador de contexto en la barra inferior de chat y elegir **Compactar contexto**. Cuando ejecuta Compact manualmente, puede usar los controles de respuesta normales. Aparece el botón de parada si el campo de mensaje está vacío. Puede poner en cola el texto y los archivos adjuntos para enviar después de los acabados compactos.

## Cápsulas de Compact { #compact-capsules }

Toque una cápsula Compact para leer su resumen. El menú de desbordamiento puede recompactar o eliminar la cápsula.

Eliminar una cápsula Compact elimina solo ese límite de resumen y vuelve a conectar la rama circundante. No elimina los mensajes de conversación originales.

!!! tip "Consejo"
    Use un presupuesto más pequeño para reducir el tamaño de la solicitud o use Compact cuando una conversación larga necesita conservar un estado anterior importante sin enviar todos los mensajes de forma textual.

!!! note "Nota"
    Compact es un resumen generado. Revise los hechos importantes en la cápsula antes de confiar en ella para un trabajo de larga duración.
