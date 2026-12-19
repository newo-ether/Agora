# Instrucciones del sistema { #system-prompts }

Abra **Ajustes → Instrucciones del sistema** para administrar configuraciones de solicitud reutilizables.

## Crear y editar { #create-and-edit }

Las nuevas solicitudes comienzan desde **En blanco** o **Predeterminado**. El editor tiene tres plantillas ordenadas:

- **Sistema** Define el mensaje completo del sistema visible del proveedor.
- **Usuario** Define los mensajes de usuario ordinarios.
- **Asistente** Define los mensajes del asistente ordinario.

Use **Añadir variable** para insertar una etiqueta redondeada en el cursor. **Texto plano** Muestra la misma plantilla con dobles brackets. **Mensaje del usuario** y **Respuesta del asistente** Marque a dónde va el texto original. Cada una de estas dos plantillas necesita exactamente una `{{prompt}}` para guardar.

Copiar o cortar una etiqueta pone su fuente, como `{{date}}`, en el portapapeles. Cuando pega, el editor enriquecido convierte las variables reconocidas en etiquetas. El texto sin formato mantiene las llaves visibles. Para mostrar un nombre de variable literal, pegue `\{{date}}`.

`{{memory_catalog}}` Enumera los nombres y las descripciones de memoria cuando se activa el acceso de memoria guardada y las herramientas de memoria.

Las variables de contexto incluyen `{{time}}`, `{{date}}`, `{{sent_time}}`, `{{sent_date}}`, `{{active_memory}}`, `{{skill_catalog}}`, `{{current_model_id}}` y `{{message_model_id}}`. `{{current_model_id}}` es el modelo seleccionado para la solicitud de salida. `{{message_model_id}}` se resuelve por separado para cada mensaje histórico ordinario del modelo que lo creó, y está vacío cuando ese mensaje no tiene identidad de modelo. El legado `{{model_id}}` permanece legible como un alias de `{{current_model_id}}` pero ya no se ofrece para las nuevas plantillas.

Ya no se ofrecen variables de orientación de herramienta guardadas más antiguas. Si una plantilla personalizada aún contiene una, aparece como un elemento desconocido removible y no aporta texto a las vistas previas ni a las solicitudes. Abrir el editor no reescribe la plantilla guardada.

Las variables se resuelven inmediatamente antes de cada solicitud de proveedor saliente, incluida la solicitud inicial, las continuaciones de la herramienta y las reintentos de transporte. `{{active_memory}}` y `{{skill_catalog}}` se capturan una vez cuando se inicia una respuesta y permanecen fijas para cada solicitud de esa respuesta para preservar la estabilidad del caché de aviso. Las ediciones de respuesta media se aplican a la siguiente respuesta; La memoria activa actual se puede leer con `active_memory_read`. Las vistas previas del editor usan valores de ejemplo sin congelar valores de solicitud futuros.

La plantilla de sistema estructurada seleccionada posee plenamente el indicador de sistema ordinario. Agora no agrega la memoria oculta, la habilidad, el tiempo de ejecución o el texto de orientación de la herramienta. La plantilla predeterminada comienza con un elemento de texto editable que contiene respuesta, herramientas, memoria, habilidades, conversaciones pasadas, web, dispositivos, subagentes y automatización, y pregunta al usuario. Estas secciones permanecen presentes independientemente de las herramientas habilitadas. El catálogo de memoria y el catálogo de habilidades siguen, con la última memoria activa. Disponibilidad de la herramienta de control de configuración de acceso; La eliminación de una variable elimina su contenido del indicador.

Las plantillas de usuario y asistente solo se aplican a los mensajes de conversación ordinarios. Los mensajes de herramientas, la compactación del contexto, la generación de títulos y otras rutas de generación especiales mantienen sus formatos dedicados. El ahorro es explícito. Dejar a un editor cambiado pregunta si descartar su borrador.

## Administrar y seleccionar { #manage-and-select }

Las solicitudes se pueden editar, duplicar, eliminar y marcar como valor predeterminado global. Una conversación puede heredar ese valor predeterminado o seleccionar otro aviso guardado.

Solo las copias exactas y no modificadas de los valores predeterminados integrados más antiguos conocidos se actualizan automáticamente. Se conservan los envoltorios de texto y mensajes personalizados del sistema. El valor predeterminado incorporado lo define la aplicación y puede cambiar con el comportamiento del producto.
