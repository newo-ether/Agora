# Transcripción de imágenes { #image-transcription }

Abra **Ajustes → Transcripción de imágenes** para configurar la descripción/transcripción de imagen automática para los modelos que lo necesiten.

## Controles { #controls }

- Habilitar o deshabilitar la transcripción de imágenes.
- Seleccione el modelo de transcripción.
- Edite el mensaje de transcripción.
- Elija los modelos de chat de destino que deberían usar la transcripción.
- Establezca el tamaño del lote de 1 a 10 (predeterminado 3).

El modelo de transcripción seleccionado utiliza la clave API y la URL base de su proveedor configurado. Las imágenes y el aviso se envían a ese proveedor cuando se ejecuta la transcripción. No se habilitan modelos de destino de forma predeterminada aunque la configuración de la función principal esté habilitada.

Los límites del proveedor, el tamaño de la imagen y el tamaño de los lotes afectan la latencia y la fiabilidad; No existe una garantía de precisión universal para un lote más pequeño.

Ver [Modelos](models.md) y [Privacidad y seguridad](privacy.md).
