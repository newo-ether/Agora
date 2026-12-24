# Buscar conversaciones { #conversation-search }

Abra **Ajustes → Búsqueda de conversaciones** para configurar la palabra clave y el acceso semántico a conversaciones anteriores.

## Acceso { #access }

**Acceder a conversaciones anteriores** está habilitado de forma predeterminada. Desactívelo para evitar que la herramienta de búsqueda de conversación del modelo recupere el contenido de la conversación anterior. Los permisos de memoria activa y memoria guardada se configuran por separado.

## Escondite { #caching }

**Almacenar en caché los mensajes nuevos automáticamente** está habilitado de forma predeterminada. Con un modelo de incrustación activa, Agora indexa los mensajes de búsqueda persistentes recientemente. Cuando cambia el modelo de inserción activa, también llena las incrustaciones de mensajes que faltan en ese modelo mientras la memoria caché automática está habilitada.

Cuando el almacenamiento en caché automático está desactivado, los mensajes nuevos permanecen sin almacenar en caché hasta que comience a almacenar en caché manualmente. **Mostrar notificación de mensajes sin caché** solo se ve en este estado y controla los recordatorios que pueden ofrecer una acción **Cachear ahora**.

## Métodos de búsqueda { #search-methods }

Elija **Palabra clave** o **Semántica (RAG)** Independientemente para:

- **Método de búsqueda del modelo**, utilizado por las llamadas de herramientas de modelo;
- **Método de búsqueda manual**, utilizado por la barra de búsqueda en el cajón de conversación.

No se puede seleccionar la búsqueda semántica hasta que se configure al menos un modelo de inserción. La búsqueda de palabras clave no requiere una memoria caché de incrustación.

## Modelos de inserción { #embedding-models }

Agregue puntos finales de incrustación remota o importe modelos de incrustación GGUF local. Un modelo está activo a la vez. Cada fila muestra si el modelo es local o remoto y cuántos mensajes de búsqueda se almacenan en caché.

Para la búsqueda de texto local, **Modelos recomendados** ofrece EmbeddingGemma 300M, EmbeddingGemma 2 y QWEN3 Embedding 0.6b. Descargue un modelo en su fila, guarde el borrador y elija el modelo activo.

Use **Caché** para llenar las incrustaciones faltantes. Un caché en cola sin un total de confianza **Cargando**. Una vez que comienza el trabajo, la fila muestra el recuento restante de una generación y el progreso determinado hasta que se complete la actualización final de conteo y libro mayor. Un trabajador fallido mantiene su último conteo restante confiable y ofrece **Reintentar**. La finalización exitosa se ajusta directamente a **Volver a cachear**, que solicita confirmación antes de reconstruir el caché de ese modelo. Cambiar el modelo activo también puede llenar las entradas faltantes cuando está habilitado el caché automático.

Para pausar la indexación, seleccione **Detener** del menú de tres puntos del modelo o de su sección de caché. Esto mantiene los vectores existentes y detiene el trabajo automático para ese modelo en este dispositivo. Otros modelos y la preferencia global de caché automática no cambian. Use **Caché** para reanudar o **Volver a cachear** para reconstruir.

Los modelos de inserción remota reciben el texto que debe estar incrustado. Los metadatos de índice y caché se almacenan localmente.

## Recuperación avanzada { #advanced-retrieval }

Configurar:

- un rango de contexto de 4 a 32 pasos de conversación;
- 5-30 resultados devueltos;
- un umbral de similitud de 0 a 1 (predeterminado 0,5).

Ver [Embeddings y RAG](embedding.md), [Memoria y caché](memory.md) y [Privacidad y seguridad](privacy.md).
