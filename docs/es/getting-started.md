# Primeros pasos { #getting-started }

Agora requiere Android 8.0 o posterior. Elija un proveedor alojado o un modelo local durante la configuración.

## Instalar { #install }

Instale Agora desde F-Droid, Google Play o la página de lanzamientos en GitHub. Las funciones dependen de la distribución. La versión de F-Droid incluye el entorno aislado de Alpine.

## Configuración inicial { #first-setup }

1. Abra el cajón de conversación y seleccione **Ajustes**.
2. Abra **Proveedores**. Inicie sesión con **Cuenta de ChatGPT** o **Cuenta de DeepSeek**, ingrese las credenciales de un proveedor de API o configure un modelo local. Consulte [Modelos locales](local-model.md). El inicio de sesión de cuenta también está disponible en la pantalla de bienvenida.
3. Abra **Modelos**, sincronice modelos de proveedores y active los modelos que desee utilizar.
4. Regrese a una conversación y seleccione un modelo en la barra inferior.
5. Enviar un mensaje.

Las solicitudes van directamente al punto final configurado para el proveedor seleccionado. Revise [Proveedores de API](provider.md), [Modelos](models.md) y [Privacidad y seguridad](privacy.md).

## Construir desde la fuente { #build-from-source }

El proyecto actual apunta a Android SDK 36 y utiliza el flujo de trabajo de compilación del repositorio con JDK 21. Deben instalarse Android Studio y los componentes necesarios de Android SDK/NDK. Siga las instrucciones del repositorio y use los scripts de compilación raíz en lugar de asumir una línea base SDK/JDK más antigua.

## Configuración opcional { #optional-setup }

- Configure el contexto y Compact en [Contexto](context.md).
- Habilite las herramientas externas en [Llamadas a herramientas](tools.md).
- Importe un modelo GGUF bajo [Modelos locales](local-model.md).
- Configure el idioma y la apariencia en [Apariencia](appearance.md) y [Idioma](language.md).
