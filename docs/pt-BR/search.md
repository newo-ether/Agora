# Pesquisar conversas { #conversation-search }

Abra **Configurações → Pesquisa de conversas** para configurar a palavra-chave e o acesso semântico a conversas anteriores.

## Acesso { #access }

**Acessar conversas anteriores** é ativado por padrão. Desative-o para impedir que a ferramenta de busca de conversas do modelo recupere o conteúdo da conversa anterior. As permissões de memória ativa e de memória salva são configuradas separadamente.

## Cache { #caching }

**Armazenar novas mensagens em cache automaticamente** é ativado por padrão. Com um modelo de incorporação ativo, o Agora indexa mensagens recém-persistidas. Quando você alterna o modelo de incorporação ativa, ele também preenche as incorporações de mensagens ausentes desse modelo enquanto o cache automático está ativado.

Quando o cache automático está desativado, as novas mensagens permanecem sem armazenamento até que você comece a armazenar manualmente. **Mostrar notificação de mensagens não armazenadas em cache** é visível apenas neste estado e controla os lembretes que podem oferecer uma ação **Armazenar em cache agora**.

## Métodos de pesquisa { #search-methods }

Escolha **Palavra-chave** ou **Semântica (RAG)** de forma independente para:

- **Método de pesquisa do modelo**, usado por chamadas de ferramentas de modelo;
- **Método de pesquisa manual**, usado pela barra de pesquisa na gaveta da conversa.

A pesquisa semântica não pode ser selecionada até que pelo menos um modelo de incorporação seja configurado. A pesquisa de palavras-chave não requer um cache de incorporação.

## Incorporando modelos { #embedding-models }

Adicione terminais de incorporação remota ou importe modelos locais de incorporação do GGUF. Um modelo está ativo por vez. Cada linha mostra se o modelo é local ou remoto e quantas mensagens pesquisáveis são armazenadas em cache para ele.

Para pesquisa de texto local, **Modelos recomendados** oferece EmbeddingGemma 300M, EmbeddingGemma 2 e Qwen3 embedding 0.6B. Baixe um modelo em sua linha, salve o rascunho e escolha o modelo ativo.

Use **Cache** para preencher as incorporações ausentes. Um cache enfileirado sem um total confiável mostra **Carregando**. Depois que o trabalho começa, a linha mostra a contagem restante de uma geração e o progresso determinado até que a contagem final e a atualização do livro sejam concluídas. Um trabalhador com falha mantém sua última contagem confiável e oferece **Tentar novamente**. A conclusão bem-sucedida se estabelece diretamente em **Recriar cache**, que pede confirmação antes de reconstruir o cache desse modelo. Alterar o modelo ativo também pode preencher as entradas ausentes quando o cache automático está habilitado.

Para pausar a indexação, escolha **Parar** no menu de três pontos do modelo ou na seção de cache. Isso mantém os vetores existentes e pausas o trabalho automático para esse modelo neste dispositivo. Outros modelos e a preferência global do cache automático permanecem inalterados. Use **Cache** para retomar ou **Recriar cache** para reconstruir.

Os modelos de incorporação remota recebem o texto que deve ser incorporado. Os metadados do índice e do cache são armazenados localmente.

## Recuperação avançada { #advanced-retrieval }

Configurar:

- Um contexto varia de 4 a 32 etapas de conversa;
- 5–30 resultados retornados;
- Um limite de similaridade de 0–1 (padrão 0,5).

Consulte [Embeddings e RAG](embedding.md), [Memória e cache](memory.md) e [Privacidade e segurança](privacy.md).
