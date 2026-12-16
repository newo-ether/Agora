# Búsqueda web { #web-search }

Abra **Ajustes → Búsqueda web** para elegir un backend de búsqueda y un recuento de resultados.

Si el proveedor admite su propio servicio de búsqueda, también puede usarlo desde el campo de mensaje. **Búsqueda de OpenAI** Utiliza respuestas, incluida la cuenta ChatGPT. **Búsqueda de DeepSeek** está disponible para DeepSeek y DeepSeek cuenta. **Búsqueda de Google** Utiliza puesta a tierra de Gemini. Cada conmutador etiquetado controla la búsqueda de ese proveedor por separado de la herramienta General **Búsqueda web**.

## Proveedores { #providers }

Agora Apoya a Brave, Kagi, Serper, Tavily, Exa, DeepSeek, SearXNG y DuckDuckGo. La mayoría requiere credenciales; SearXNG Requiere la URL de la instancia. DuckDuckGo y Exa funcionan sin una clave API. De forma predeterminada, Agora intenta extraer los resultados de DuckDuckGo. EXA ofrece un punto final MCP público que no requiere ninguna clave.

La búsqueda web está habilitada de forma predeterminada. El recuento de resultados predeterminado es 5 y se puede configurar de 1 a 10.

## Exa { #exa }

Exa es una API de búsqueda neuronal que devuelve puntos destacados de página en lugar de simples fragmentos. La consulta se envía como el texto de búsqueda y el objetivo de clasificación, y los aspectos más destacados de cada resultado se convierten en la descripción que ve el modelo.

- Las búsquedas de **Sin clave.** van al punto final MCP público de Exa (`https://mcp.exa.ai/mcp`) como una llamada a la herramienta `web_search_exa`, que no necesita credenciales. El punto final responde como un flujo de eventos cuyo bloque de texto enumera `Title:`, `URL:`, `Published:`, `Author:` y `Highlights:` para cada resultado, separados por `---`.
- **Con clave.** Una clave de [dashboard.exa.ai](https://dashboard.exa.ai) cambia ese proveedor al punto final de descanso facturado (`https://api.exa.ai/search`) con `x-api-key`, solicitando `highlights` contenido directamente como JSON.

Ambas rutas limitan los resultados al conteo configurado localmente.

## DeepSeek { #deepseek }

DeepSeek Search es la API de búsqueda independiente de DeepSeek para LLM, facturada por solicitud. Introduce una clave API de DeepSeek en los ajustes de Búsqueda web. Es independiente del interruptor **DeepSeek Search** del proveedor en el campo de mensaje.

Las solicitudes van a `POST https://api.deepseek.com/v1/tools/search` con `query` y el `count` configurado (1–10). Los resultados se limitan localmente; cada resultado usa `summary` como descripción para el modelo y recurre a `snippet` si `summary` está vacío.

## Flujo de datos { #data-flow }

Las consultas se envían directamente al proveedor de búsqueda seleccionado. Los fragmentos y enlaces devueltos se pueden almacenar en la conversación como datos de la herramienta y enviarlos al modelo de chat durante el bucle de agente. Las políticas, las cuotas y la disponibilidad del proveedor son externas a Agora y pueden cambiar.

Ver [Llamadas a herramientas](tools.md) y [Privacidad y seguridad](privacy.md).
