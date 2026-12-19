# Embeddings e RAG { #embedding-rag }

Modelos de incorporação convertem texto de conversa em vetores usados pela busca de conversa semântica. Configure-os em **Configurações → Pesquisa de conversas**.

## Provedores e predefinições { #providers-and-presets }

Atualmente, as predefinições disponíveis incluem:

- OpenAI: `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- Mistral: `mistral-embed`
- Voyage AI: `voyage-3-large`, `voyage-3-lite`, `voyage-code-3`
- SiliconFlow: `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter: Rotas do modelo de incorporação do OpenAI
- Ollama, um modelo de incorporação local ou um terminal personalizado

As incorporações remotas usam as credenciais e o URL base configurados para o provedor selecionado. O texto enviado para incorporação deixa, portanto, o dispositivo para esse provedor. As incorporações locais permanecem no dispositivo.

## RAG Controles { #rag-controls }

- Faixa de contexto: 4 a 32 etapas de conversação, em etapas de 4
- Contagem de resultados: 5–30, em etapas de 5
- Limite de similaridade: 0–1 (padrão 0,5)

Alterar o modelo de incorporação pode exigir que o conteúdo indexado existente seja incorporado novamente antes que os resultados sejam concluídos. Consulte [Pesquisar conversas](search.md) e [Privacidade e segurança](privacy.md).
