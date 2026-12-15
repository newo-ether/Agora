# Parámetros de generación { #generation }

Abra **Ajustes → Generación** para configurar los parámetros de solicitud predeterminados. Las anulaciones específicas de conversación pueden reemplazar estos valores.

## Parámetros comunes { #common-parameters }

- La temperatura controla la aleatoriedad.
- La parte superior P limita la masa de probabilidad acumulada.
- La parte superior K limita los tokens de candidatos donde se admite.
- Los tokens de salida máximos limitan la respuesta generada.
- Las penas de frecuencia y presencia desalientan la repetición donde se admite.

Agora Envía sólo parámetros admitidos por el protocolo de proveedor seleccionado.

## Razonamiento { #thinking }

Habilite un presupuesto de pensamiento y elija un presupuesto de token o un nivel de razonamiento compatible: **Muy bajo**, **Baja**, **Media**, **Alta**, **Muy alto** o **Máximo**. El soporte de proveedores y modelos varía; Los controles no admitidos pueden ser ignorados o traducidos por ese adaptador de proveedor.

## Nivel de servicio compatible con OpenAI { #openai-compatible-service-tier }

Para puntos finales compatibles, el nivel de servicio puede ser **Desactivado**, **Automático**, **Predeterminado**, **Flexible** o **Rápido**. El proveedor controla la disponibilidad, la latencia y la facturación.

## Calidad de imagen { #image-quality }

La calidad de imagen se aplica a las nuevas imágenes que Agora prepara para la entrada del modelo, incluidos archivos adjuntos, imágenes de herramientas, imágenes generadas, capturas de pantalla del teléfono, páginas PDF y marcos de video. Elija Luz (1024 px / JPEG 75), equilibrado (2048 px / JPEG 80, predeterminado), alto (4096 px / JPEG 95) o personalizado. Custom admite un borde más largo de 128 a 8192 px y calidad JPEG de 1 a 100. Los ajustes se guardan de inmediato. Los valores personalizados se conservan al cambiar de perfil. Las imágenes con transparencia se guardan en PNG. Las imágenes ráster existentes nunca se amplían.

La calidad cambiante afecta el procesamiento posterior. Los archivos adjuntos, el historial y las solicitudes en cola o reintentadas mantienen sus bytes de imagen existentes. Los lotes de PDF y de video mantienen la calidad seleccionada cuando se inicia el procesamiento. Las imágenes de sesión remota conservan sus bytes recibidos originales.

## Configuración relacionada { #related-settings }

Presupuesto de contexto y Compact se configuran por separado en [Contexto](context.md). Los títulos automáticos usan [Generación de títulos](title-generation.md) y los valores predeterminados específicos de la imagen usan [Generación de imágenes](image-generation.md).
