# Preguntas frecuentes { #frequently-asked-questions }

## ¿Pasan las solicitudes de chat por un servidor de Agora? { #does-agora-operate-a-chat-relay }

No. Las conversaciones se almacenan localmente y las solicitudes de chat van desde el dispositivo al proveedor o punto final que configure. Agora realiza otras solicitudes de red opcionales/directas, por ejemplo, actualizaciones de comprobaciones, calificaciones enviadas explícitamente o informes de fallas, búsqueda web, MCP, incrustaciones, servicios de imágenes y shell remoto. Consulte [Privacidad y seguridad](privacy.md).

## ¿Dónde se almacenan las claves API? { #where-are-api-keys-stored }

Las configuraciones secretas normalmente usan un sobre AES-256-GCM respaldado por el almacén de claves de Android. Los valores heredados se aceptan como texto sin formato, y la falla de cifrado recae deliberadamente en el texto sin formato en lugar de perder el valor. Si incluye secretos en una copia de seguridad, también están sin cifrar dentro de ese archivo; Proteja el dispositivo y el archivo en consecuencia.

## ¿Qué idiomas de interfaz están disponibles? { #which-interface-languages-are-available }

Sistema predeterminado más inglés, árabe, alemán, español, francés, japonés, coreano, portugués brasileño, ruso, vietnamita, chino simplificado y chino tradicional. El manual web puede recurrir al inglés cuando una traducción mantenida no está disponible.

## ¿Por qué no aparece un modelo? { #why-is-a-model-missing }

Abra **Ajustes → Modelos**, sincronice proveedores y active el modelo. Los modelos personalizados también se pueden agregar manualmente. Las credenciales de proveedor y las URL base deben ser válidas.

## ¿Cómo afecta Compact al historial de la conversación? { #how-does-compact-affect-my-history }

Compact marca el punto hasta el que se ha resumido la conversación y conserva los mensajes originales. Como en cualquier generación, los mensajes que envíes mientras se crea el resumen se ponen en cola. Al eliminar la cápsula se restaura el límite anterior sin perder el contenido de la conversación. Consulta [Contexto](context.md).

## ¿Conch usa siempre cifrado de extremo a extremo? { #is-conch-always-end-to-end-encrypted }

Solo cuando el dispositivo Conch tiene una clave API. Las solicitudes Conch autenticadas utilizan su intercambio de claves firmado y el protocolo de solicitud cifrada. Un servidor de claves en blanco acepta JSON simple en la capa de aplicación, basándose solo en HTTPS si su URL usa HTTPS. Consulte [Terminal remota (Conch)](shell.md).

## ¿Todas las versiones incluyen el entorno aislado de Alpine? { #are-local-models-available-in-every-build }

La disponibilidad de Alpine Sandbox depende de la versión de la aplicación. La versión distribuida a través de F-Droid incluye las características de Sandbox en este manual. La versión de Google Play no los incluye.

## ¿Cómo hago una copia de seguridad de los datos? { #how-do-i-back-up-data }

Usa **Ajustes → Importar y exportar**. El archivo `.agora` es un archivo zip, con categorías seleccionables y secretos opcionales. Consulte [Importar y exportar](import-export.md).
