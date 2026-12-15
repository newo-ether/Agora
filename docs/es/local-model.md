# Modelos locales { #local-models }

Agora puede importar modelos de lenguaje GGUF para la inferencia de llama.cpp en el dispositivo.

## Importar { #import }

Abra **Ajustes → Proveedores → Local** e importe un archivo GGUF. Agora copia el modelo en el almacenamiento administrado por aplicaciones; Se puede asociar un archivo de proyección multimodal opcional cuando se admite. Los modelos importados se habilitan automáticamente y se pueden seleccionar desde **Ajustes → Modelos** o el selector de modelos de chat.

Elija **Modelos recomendados** en el Editor de modelos local o durante la configuración. Toque el icono de descarga para comenzar. Toque el timbre para hacer una pausa, luego reanuda con el icono de reproducción o elimine la descarga parcial con ×.

Elija entre QWEN3.5 (0.8B, 2B, 4B), Gemma 4 (E2B IT, E4B IT) y MiniCPM5 (1B, 2B). En dispositivos con memoria limitada, pruebe primero QWEN3.5 0.8B o MiniCPM5 1B. Para QWEN3.5 y Gemma 4, seleccione **mmproj** antes de descargar para incluir el proyector de visión coincidente para la entrada de imagen. El tamaño y el progreso luego cubren ambos archivos. Déjalo sin marcar solo para texto.

## Configurar y usar { #configure-and-use }

La capacidad de generación y contexto específico del modelo depende de la GGUF y la memoria del dispositivo disponible. Los grandes tamaños y modelos de contexto requieren más RAM y pueden ser lentos o fallar en dispositivos restringidos.

## Borrar { #delete }

Al eliminar un modelo local importado, se elimina el GGUF administrado de Agora y el archivo de proyección asociado. No elimina un archivo de origen no relacionado fuera del almacenamiento administrado de Agora.

Revise [Modelos](models.md), [Parámetros de generación](generation.md) y [Privacidad y seguridad](privacy.md). Solo la versión F-Droid incluye el Sandbox Alpine separado. No lo necesita para ejecutar modelos con llama.cpp.
