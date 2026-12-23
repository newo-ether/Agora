# Pesquisa na web { #web-search }

Abra **Configurações → Pesquisa na web** para escolher um back-end de pesquisa e uma contagem de resultados.

Se o provedor suportar seu próprio serviço de pesquisa, você também poderá usá-lo no campo de mensagem. **Pesquisa OpenAI** Usa respostas, incluindo a conta ChatGPT. **Pesquisa DeepSeek** está disponível para DeepSeek e DeepSeek conta. **Pesquisa Google** Usa o aterramento Gemini. Cada switch rotulado controla a pesquisa desse provedor separadamente da ferramenta **Pesquisa na web** geral.

## Provedores { #providers }

Agora Suporta Brave, Kagi, Serper, Tavily, Exa, DeepSeek, SearXNG e DuckDuckGo. A maioria exige credenciais; SearXNG Requer o URL da instância. DuckDuckGo e Exa funcionam sem uma chave de API. Por padrão, o Agora tenta extrair os resultados do DuckDuckGo. O EXA oferece um terminal MCP público que não requer chave.

A pesquisa na Web é ativada por padrão. A contagem de resultados padrão é 5 e pode ser definida de 1 a 10.

## Exa { #exa }

Exa é uma API de pesquisa neural que retorna os destaques da página em vez de trechos simples. A consulta é enviada como o texto de pesquisa e o objetivo de classificação, e os destaques de cada resultado se tornam a descrição que o modelo vê.

- **Sem chave.** As pesquisas vão para o terminal MCP público do Exa (`https://mcp.exa.ai/mcp`) como uma chamada de ferramenta `web_search_exa`, que não precisa de credenciais. O terminal responde como um fluxo de eventos cujo bloco de texto lista `Title:`, `URL:`, `Published:`, `Author:` e `Highlights:` para cada resultado, separados por `---`.
- **Com chave.** Uma chave de [dashboard.exa.ai](https://dashboard.exa.ai) muda esse provedor para o terminal REST (`https://api.exa.ai/search`) com `x-api-key`, solicitando o conteúdo `highlights` diretamente como JSON.

Ambos os caminhos limitam os resultados para a contagem configurada localmente.

## DeepSeek { #deepseek }

DeepSeek Search é a API de pesquisa independente da DeepSeek para LLMs, cobrada por solicitação. Informe uma chave de API da DeepSeek nas configurações de Pesquisa na web. Ele é separado do switch **DeepSeek Search** do provedor no campo de mensagem.

As solicitações vão para `POST https://api.deepseek.com/v1/tools/search` com `query` e o `count` configurado (1–10). Os resultados são limitados localmente; cada resultado usa `summary` como descrição para o modelo e recorre a `snippet` quando `summary` está vazio.

## Fluxo de dados { #data-flow }

As consultas são enviadas diretamente ao provedor de pesquisa selecionado. Os trechos e links retornados podem ser armazenados na conversa como dados da ferramenta e enviados para o modelo de bate-papo durante o loop agentico. Políticas de provedores, cotas e disponibilidade são externas à Agora e podem ser alteradas.

Consulte [Chamadas de ferramentas](tools.md) e [Privacidade e segurança](privacy.md).
