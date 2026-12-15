# Modelos { #models }

Abra **Ajustes → Modelos** para elegir el modelo predeterminado y decidir qué modelos configurados puede usar Agora.

## Modelo predeterminado { #default-model }

Elija el valor predeterminado global utilizado cuando una conversación no tiene una anulación de modelo. Solo los modelos habilitados aparecen en este selector y en el selector de modelos de chat.

## Modelos personalizados { #custom-models }

Si el proveedor no devuelve la identificación que necesita, agregue el modelo manualmente. Cada entrada almacena un proveedor, el ID de modelo sin procesar del proveedor y un alias de visualización opcional. El editor mantiene separados al proveedor y al ID en bruto; Donde no se almacena ningún alias explícito, Agora puede mostrar un alias amigable inferido.

Los modelos personalizados se agrupan por proveedor. Actívalos o desactívalos con sus casillas de verificación, o abre una entrada para editarla o eliminarla.

## Modelos obtenidos { #fetched-models }

**Sincronizar desde todos los proveedores** Recupera catálogos de modelos de proveedores configurados. Se omiten los proveedores no configurados y el soporte de sincronización depende del proveedor.

Cuando se abre la página, Agora inicia una sincronización solo si la huella digital de configuración del proveedor actual es diferente del último intento de sincronización completa. Un intento completo registra que capturó la huella digital incluso cuando uno o más proveedores fallan; La cancelación no lo registra. Utilice la fila de sincronización para volver a intentarlo manualmente sin cambiar la configuración del proveedor.

Durante la sincronización, la fila se fusiona más de 250 ms a **Sincronizando...** con un indicador circular de 24 dp. Agora no muestra un snackbar de inicio; Informa el resultado completado después.

Los modelos recuperados se agrupan por proveedor y pueden ser buscados por proveedor, ID de modelo sin procesar, alias almacenados o alias inferidos. La fila presenta el nombre de amigo por separado de su identidad de proveedor/API. Utilice la casilla de verificación para que un modelo esté disponible y abra su acción Alias para cambiar el nombre de la etiqueta de visualización.

Deshabilitar cualquier modelo lo elimina de la selección. Eliminar un modelo agregado manualmente elimina esa entrada de configuración local; Ninguna acción elimina los datos del proveedor remoto. Los archivos GGUF de chat importados se administran bajo el proveedor local en [Proveedores de API](provider.md).

## Nombre del proveedor en etiquetas de modelo { #provider-name-in-model-labels }

El cuadro de diálogo Cambiar nombre y el Editor de modelos personalizados incluyen **Mostrar nombre del proveedor** debajo del campo Alias. Cuando está habilitado, las etiquetas de modelo completas muestran `Model name (Provider)`; Cuando están deshabilitados, solo muestran el nombre del modelo. Cambiar o borrar el alias no cambia este interruptor. Las listas de configuración agrupadas por proveedores mantienen sus etiquetas de proveedor separadas.

Haga clic en **Guardar** para guardar tanto el alias como el conmutador. Cancelar, retroceder o descartar el diálogo descarta ambas ediciones. Los nuevos modelos muestran al proveedor de forma predeterminada. En la actualización, Agora inicializa el conmutador una vez para preservar la presentación anterior de cada modelo existente. La elección se incluye en las copias de seguridad de la configuración.

Ver [Proveedores de API](provider.md) y [Parámetros de generación](generation.md).
