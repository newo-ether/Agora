# Perguntas frequentes { #frequently-asked-questions }

## As solicitações de conversa passam por um servidor do Agora? { #does-agora-operate-a-chat-relay }

Não. As conversas são armazenadas localmente e as solicitações de bate-papo vão do dispositivo para o provedor ou do terminal que você configura. O Agora faz outras solicitações de rede opcionais/diretas, por exemplo, verificações de atualização, avaliações ou relatórios de falhas explicitamente enviados, pesquisa na web, MCP, incorporações, serviços de imagem e shell remoto. Veja [Privacidade e segurança](privacy.md).

## Onde as chaves da API são armazenadas? { #where-are-api-keys-stored }

As configurações secretas normalmente usam um envelope AES-256-GCM apoiado pelo keystore do Android. Os valores legados são aceitos como texto simples, e a falha de criptografia volta ao texto simples, em vez de perder o valor. Se você incluir segredos em um backup, eles também não serão criptografados dentro desse arquivo; Proteja o dispositivo e arquive de acordo.

## Quais idiomas de interface estão disponíveis? { #which-interface-languages-are-available }

Sistema padrão mais inglês, árabe, alemão, espanhol, francês, japonês, coreano, português brasileiro, russo, vietnamita, chinês simplificado e chinês tradicional. O manual da web pode voltar para o inglês quando uma tradução mantida não estiver disponível.

## Por que um modelo não aparece? { #why-is-a-model-missing }

Abra **Configurações → Modelos**, sincronize provedores e ative o modelo. Modelos personalizados também podem ser adicionados manualmente. As credenciais do provedor e os URLs básicos devem ser válidos.

## Como o Compact afeta o histórico da conversa? { #how-does-compact-affect-my-history }

O Compact indica até onde a conversa foi resumida e mantém as mensagens originais. Como em qualquer geração, as mensagens enviadas durante a criação do resumo entram na fila. Excluir a cápsula restaura o limite anterior e preserva o conteúdo da conversa. Veja [Contexto](context.md).

## O Conch sempre usa criptografia de ponta a ponta? { #is-conch-always-end-to-end-encrypted }

Somente quando o dispositivo Conch possui uma chave de API. As solicitações Conch autenticadas usam sua troca de chaves assinada e protocolo de solicitação criptografada. Um servidor de chave em branco aceita JSON simples na camada de aplicativo, contando apenas com HTTPS se seu URL usar HTTPS. Veja [Shell remoto (Conch)](shell.md).

## O ambiente isolado Alpine está disponível em todas as versões? { #are-local-models-available-in-every-build }

A disponibilidade do Alpine Sandbox depende da versão do aplicativo. A versão distribuída via F-Droid inclui os recursos do sandbox deste manual. A versão do Google Play não os inclui.

## Como faço o backup dos dados? { #how-do-i-back-up-data }

Use **Configurações → Importar e exportar**. O arquivo `.agora` é um arquivo ZIP, com categorias selecionáveis e segredos opcionais. Veja [Importar e exportar](import-export.md).
