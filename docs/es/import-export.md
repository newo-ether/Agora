# Importar y exportar { #import-export }

Abra **Ajustes → Importar y exportar** para mover o hacer una copia de seguridad de Agora Data.

## Agora Archivos { #agora-archives }

Un archivo `.agora` es un archivo zip versionado (actualmente en formato versión 4). Dependiendo de las categorías seleccionadas, puede contener:

- conversaciones, ejecuciones, mensajes, tareas, bucles y datos de gráficos relacionados;
- archivos adjuntos, medios de herramientas y borradores de medios;
- memoria activa, recuerdos guardados y habilidades;
- indicaciones del sistema;
- configuración de la aplicación y una fuente personalizada importada;
- Claves de API de proveedor y otros secretos, solo cuando se seleccionan explícitamente.

!!! warning "Proteger archivos que contienen secretos"
    Los secretos incluidos se almacenan sin cifrar dentro del archivo. Almacene y transfiera ese archivo con tanto cuidado como las credenciales originales.

Antes de una importación nativa, Agora carga una vista previa y enumera las categorías presentes. Elija **Combinar**, **Reemplazar** o **Omitir** de forma independiente para conversaciones, memorias, avisos del sistema, configuración y claves de API. Una versión de archivo La aplicación instalada no admite un error y deshabilita la confirmación de importación.

Carga, importación y exportación de vista previa nativa Utilice diálogos de progreso circular no cancelables etiquetados **Cargando…**, **Importando…** y **Exportando…** respectivamente.

## ChatGPT y Claude Importaciones { #chatgpt-and-claude-imports }

Los archivos zip de ChatGPT y Claude Export se pueden importar directamente. Vista previa de la exportación y elija qué conversaciones importar.

- **Combinar** Conserva otras conversaciones existentes e importa las conversaciones seleccionadas.
- **Reemplazar** Elimina todas las conversaciones existentes y solo conserva las conversaciones importadas seleccionadas. Agora muestra una segunda confirmación destructiva antes de que comience.

Estas importaciones utilizan un cuadro de diálogo de progreso lineal basado en porcentajes no cancelable. Los registros adjuntos de Claude pueden contener metadatos sin los bytes de archivo adjuntos originales, dependiendo de la exportación de origen.

## Copia de seguridad automática { #automatic-backup }

WorkManager puede crear copias de seguridad periódicas con un destino, programación, conjunto de categorías y política de retención seleccionados. La programación de fondo de Android es el mejor esfuerzo; La política de batería y el acceso al almacenamiento pueden afectar el tiempo.

ver [Privacidad y seguridad](privacy.md).
