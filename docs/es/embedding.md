# Embeddings y RAG { #embedding-rag }

Los modelos de incrustación convierten el texto de conversación en vectores utilizados por la búsqueda de conversación semántica. Configúrelos en **Ajustes → Búsqueda de conversaciones**.

## Proveedores y presets { #providers-and-presets }

Los ajustes preestablecidos disponibles actualmente incluyen:

- OpenAI: `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- Mistral: `mistral-embed`
- Viaje AI: `voyage-3-large`, `voyage-3-lite`, `voyage-code-3`
- SiliconFlow: `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter: Rutas modelo de incrustación de OpenAI
- Ollama, un modelo de inserción local o un punto final personalizado

Las incrustaciones remotas utilizan las credenciales y la URL base configuradas para el proveedor seleccionado. Por lo tanto, el texto enviado para la inserción deja el dispositivo para ese proveedor. Las incrustaciones locales permanecen en el dispositivo.

## RAG controles { #rag-controls }

- Rango de contexto: 4–32 pasos de conversación, en pasos de 4
- Recuento de resultados: 5–30, en pasos de 5
- Umbral de similitud: 0–1 (predeterminado 0,5)

Cambiar el modelo de inserción puede requerir que el contenido indexado existente se incruste nuevamente antes de que se completen los resultados. Ver [Buscar conversaciones](search.md) y [Privacidad y seguridad](privacy.md).
