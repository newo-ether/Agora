# Modelos { #models }

Abra **Configurações → Modelos** para escolher o modelo padrão e definir quais modelos configurados o Agora pode usar.

## Modelo padrão { #default-model }

Escolha o padrão global usado quando uma conversa não possui substituição de modelo. Somente modelos habilitados aparecem neste seletor e no seletor de modelos de bate-papo.

## Modelos personalizados { #custom-models }

Se o provedor não retornar o ID de que você precisa, adicione o modelo manualmente. Cada entrada armazena um provedor, o ID do modelo bruto do provedor e um alias de exibição opcional. O editor mantém o provedor e o ID RAW separados; Onde nenhum alias explícito é armazenado, o Agora pode mostrar um alias amigável inferido.

Os modelos personalizados são agrupados por provedor. Ative ou desative-os com suas caixas de seleção ou abra uma entrada para editá-la ou excluí-la.

## Modelos obtidos { #fetched-models }

**Sincronizar de todos os provedores** Recupera os catálogos de modelos de provedores configurados. Os provedores não configurados são ignorados e o suporte a sincronização depende do provedor.

Quando a página é aberta, o Agora só inicia uma sincronização se a impressão digital de configuração do provedor atual for diferente da última tentativa de sincronização completa. Uma tentativa completa grava que capturou a impressão digital, mesmo quando um ou mais provedores falham; O cancelamento não o registra. Use a linha de sincronização para tentar novamente manualmente sem alterar a configuração do provedor.

Durante a sincronização, a linha cruzada mais de 250 ms para **Sincronizando...** com um indicador circular de 24 DP. Agora não mostra uma lanchonete inicial; Ele relata o resultado concluído posteriormente.

Os modelos buscados são agrupados por provedor e podem ser pesquisados pelo provedor, ID do modelo bruto, alias armazenados ou alias inferidos. A linha apresenta o nome amigável separadamente de seu provedor/identidade da API. Use a caixa de seleção para disponibilizar um modelo e abra sua ação de alias para renomear o rótulo da tela.

Desabilitar qualquer modelo o remove da seleção. A exclusão de um modelo adicionado manualmente remove essa entrada de configuração local; Nenhuma ação exclui os dados do provedor remoto. Os arquivos GGUF de bate-papo importados são gerenciados sob o provedor local em [Provedores de API](provider.md).

## Nome do provedor nas etiquetas do modelo { #provider-name-in-model-labels }

A caixa de diálogo Renomear e o editor de modelo personalizado incluem **Mostrar nome do provedor** abaixo do campo Alias. Quando ativado, os rótulos completos do modelo mostram `Model name (Provider)`; Quando desativados, eles mostram apenas o nome do modelo. Alterar ou limpar o alias não altera essa opção. As listas de configurações agrupadas pelo provedor mantêm seus rótulos separados de provedores.

Clique em **Salvar** para salvar o alias e o interruptor. Cancelar, voltar ou descartar a caixa de diálogo descarta ambas as edições. Novos modelos mostram o provedor por padrão. Na atualização, o Agora inicializa o interruptor uma vez para preservar a apresentação anterior de cada modelo existente. A escolha está incluída nos backups de configurações.

Consulte [Provedores de API](provider.md) e [Parâmetros de geração](generation.md).
