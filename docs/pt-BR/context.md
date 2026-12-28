# Contexto { #context }

As configurações de contexto controlam o quanto o histórico de conversas está disponível para cada geração e o que o Agora faz quando essa história se aproxima do orçamento de token configurado.

## Janela de contexto { #context-window }

O limite global é medido em tokens. Os valores predefinidos vão de **4K** a **1M**. O valor inicial é **256K**.

O orçamento inclui a solicitação do provedor: instruções do sistema, definições de ferramentas habilitadas, texto de anexo ou transcrição de imagem armazenada e o ramo de conversa selecionado. A Agora estima esses custos localmente e mantém as mensagens completas mais recentes que se encaixam. Uma rodada completa de chamadas de ferramentas nunca é dividida.

O indicador de contexto na barra inferior do bate-papo mostra o uso estimado. A estimativa pode ser diferente da contabilidade final do provedor porque os tokenizadores e a formatação do lado do provedor variam.

A janela definida nas configurações avançadas da conversa tem prioridade. Caso contrário, o Agora usa o valor salvo no editor do modelo. Limpe o campo para voltar à detecção automática. Se o modelo remoto não for reconhecido, vale a configuração global atual. Modelos locais usam o tamanho de contexto definido para eles.

## Visualize Roll-out de contexto { #visualize-context-roll-out }

Ative **Visualizar a expansão do contexto** para escurecer as mensagens que estão fora da janela atual do provedor visível. As mensagens permanecem na conversa e podem se tornar visíveis para o modelo novamente após trocar de ramificações ou aumentar o orçamento.

## Contexto Compact { #context-compact }

Context Compact resume o contexto mais antigo em uma cápsula Compact durável, mantendo as mensagens recentes literalmente. As mensagens originais não são excluídas.

- A **compactação automática** começa quando o uso estimado atinge o limite configurado (90% por padrão).
- Em **Modelo de compactação**, escolha um modelo ativo para criar resumos. Quando a preservação do contexto está ativada, o Agora usa o modelo da conversa.
- **Mensagens recentes a manter** Conserva 0–20 mensagens recentes literalmente após o limite Compact.
- **Prompt de compactação** Controla as instruções de resumo.

Você também pode abrir o indicador de contexto na barra inferior do bate-papo e escolher **Compactar contexto**. Quando você executa manualmente o Compact, você pode usar os controles de resposta normais. O botão Parar aparece se o campo de mensagem estiver vazio. Você pode enfileirar textos e anexos para enviar após os acabamentos compactos.

## Cápsulas do Compact { #compact-capsules }

Toque em uma cápsula Compact para ler seu resumo. O menu de estouro pode recompactar ou excluir a cápsula.

A exclusão de uma cápsula Compact remove apenas esse limite de resumo e reconecta a ramificação ao redor. Ele não exclui as mensagens de conversa originais.

!!! tip "Dica"
    Use um orçamento menor para reduzir o tamanho da solicitação ou use o Compact quando uma conversa longa precisar preservar um estado anterior importante sem enviar literalmente todas as mensagens antigas.

!!! note "Observação"
    Compact é um resumo gerado. Revise os fatos importantes na cápsula antes de confiar nela para um trabalho de longa duração.
