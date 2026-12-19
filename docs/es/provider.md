# Proveedores de API { #api-providers }

Abra **Ajustes → Proveedores**, luego seleccione un proveedor para editar su punto final, protocolo, credenciales o modelos locales.

## Proveedores integrados { #built-in-providers }

Agora Incluye configuraciones para OpenAI, Anthropic, Google Gemini, DeepSeek, DashScope/Qwen, OpenRouter, OpenCode GO, GROQ, Ollama y modelos locales. Los catálogos de proveedores y el comportamiento de punto final pueden cambiar independientemente de la aplicación.

Para un proveedor remoto, el campo URL base muestra su valor predeterminado incorporado efectivo cuando no se almacena ninguna anulación. Los proveedores sin un punto final incorporado pueden mostrar un marcador de posición en su lugar. Una anulación en blanco se resuelve al valor predeterminado del proveedor donde existe uno. Las ediciones de URL base se guardan automáticamente después de una pausa de 500 ms; No hay ninguna acción de guardado separada.

### Inicio de sesión de cuenta { #account-sign-in }

Elija **Cuenta de ChatGPT** o **Cuenta de DeepSeek** para iniciar sesión con el servicio correspondiente. La cuenta ChatGPT siempre usa la API de respuestas. Los modelos disponibles, los niveles de pensamiento y los niveles de servicio dependen del proveedor y modelo. **Rápido** Cambia el nivel de servicio por separado del esfuerzo de pensamiento.

## Proveedores personalizados { #custom-providers }

Un punto final personalizado puede utilizar un protocolo compatible con OpenAI Google o Anthropic. Configure su URL y protocolo base para que coincida con el servidor. La sincronización del modelo sigue el protocolo seleccionado, y los modelos aún se pueden agregar manualmente cuando el descubrimiento no está disponible.

**Responses API** Conmuta de finalizaciones de chat al punto de conexión `/responses` del proveedor. Está disponible para el proveedor de OpenAI incorporado y los proveedores personalizados utilizando el protocolo compatible con OpenAI.

## Claves API { #api-keys }

Un proveedor puede almacenar varias claves API con nombre. Seleccione el botón de radio al lado de una tecla para que sea activo para ese proveedor. Las claves se pueden agregar, editar o eliminar de forma independiente.

Las claves de API se almacenan en preferencias en lugar de en la base de datos de conversación de la sala. `SecretCrypto` Normalmente se aplica un sobre AES-256-GCM de un almacén de claves de Android, pero el texto sin formato heredado sigue siendo legible y el error de cifrado recurre al texto sin formato en lugar de perder el valor. Las solicitudes envían la credencial activa solo al destino configurado cuando sea necesario. Dado que la URL base determina el servidor contactado, verifique cuidadosamente los puntos finales personalizados.

## Caché de aviso de OpenAI { #openai-prompt-caching }

La cuenta de OpenAI y ChatGPT envían la misma ID de conversación que `prompt_cache_key` a través de giros ordinarios y llamadas a herramientas. En un punto final compatible con OpenAI personalizado, use **Avanzado → Caché** para controlar esta clave. Apagarlo omite la clave y mantiene el formato de mensaje del sistema habitual del punto final.

Para GPT-6.2 y posteriores, Agora coloca una guía reutilizable al principio como un mensaje de desarrollador. Los puntos finales personalizados habilitados para OpenAI y Cache utilizan este diseño en ambas API. El servicio decide cuántos tokens puede reutilizar. Los cambios en el modelo, las herramientas o las primeras instrucciones pueden reducir las lecturas de caché. Consulte [Caché de aviso de OpenAI](https://developers.openai.com/api/docs/guides/prompt-caching).

## Anthropic Caché { #anthropic-cache }

Para los proveedores Anthropic integrados y personalizados que utilizan el protocolo Anthropic, **Avanzado** aparece debajo de las claves API. **Caché** está activado por defecto. Mientras está habilitado, **Duración de la caché** ofrece **5m** y **1h**, con **1h** seleccionado de forma predeterminada. Cada proveedor guarda los cambios inmediatamente.

Desactivar la memoria caché omite el marcador de solicitud `cache_control` de nivel superior de Agora y conserva la duración seleccionada para más adelante. No deshabilita el almacenamiento en caché agregado por un relé. Haga coincidir la duración con su política de retransmisión o desactive el marcador de Agora cuando el relé administra el almacenamiento en caché. Cambiar un proveedor personalizado a otro protocolo oculta estos controles sin borrar sus valores.

## Modelos locales { #local-models }

El proveedor **Local** importa modelos de chat desde archivos GGUF. Cada entrada tiene una ID de modelo y un alias, tamaño de contexto, temperatura, P superior y configuración de token de salida máxima. Un proyector de visión opcional (`.mmproj`) agrega soporte de visión y se muestra en la fila del modelo.

Use **Retención del modelo inactivo** en Avanzado para elegir cuánto tiempo permanece cargado un modelo local no utilizado antes de que Agora lo descargue. Al eliminar una entrada local, se elimina el modelo y el proyector propiedad de la aplicación. Cuando una edición reemplaza o elimina un proyector, Agora elimina la copia anterior del proyector.

Las exportaciones opcionales pueden incluir secretos de proveedor, pero esos secretos no están cifrados dentro del archivo. Ver [Modelos](models.md), [Modelos locales](local-model.md), [Importar y exportar](import-export.md) y [Privacidad y seguridad](privacy.md).
