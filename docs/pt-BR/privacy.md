# Privacidade e segurança { #privacy-security }

Agora é um cliente BYOK. Ele não opera um retransmissão para conclusão de bate-papo: as solicitações vão do seu dispositivo para o provedor, servidor de modelo ou endpoint da ferramenta que você configura.

## Dados armazenados no dispositivo { #data-stored-on-the-device }

Conversas, árvores de mensagens, tarefas, loops, memórias, prompts, anexos e mídia de ferramentas são armazenados em bancos de dados/arquivos gerenciados pela Agora. As configurações comuns usam as preferências do Android. As configurações secretas normalmente usam um envelope AES-256-GCM apoiado pelo keystore do Android; Legado PlainText permanece legível e a falha de criptografia armazena deliberadamente o texto simples em vez de perder o valor.

A exclusão de dados do aplicativo ou a desinstalação do aplicativo remove os dados gerenciados pelo aplicativo, a menos que o backup do Android ou um arquivo exportado os preservem.

## Quando os dados saem do dispositivo { #when-data-leaves-the-device }

Somente recursos que você usa criam o tráfego correspondente:

- As solicitações de bate-papo, título, transcrição, imagem e incorporação vão para o modelo/fornecedor selecionado
- As consultas da Web vão para o provedor de pesquisa selecionado
- As chamadas MCP vão para servidores MCP habilitados
- Conch ou SSH as operações vão para os dispositivos configurados
- Remote envia solicitações, respostas e uploads selecionados para o computador Filo configurado e recebe o histórico e as imagens solicitadas
- A conta OpenAI e ChatGPT recebem o ID de conversa como uma chave de cache de prompt. Os terminais personalizados do OpenAI o recebem quando o cache está habilitado
- As verificações de atualização recuperam os metadados da versão na inicialização do aplicativo, no máximo uma vez por dia
- O formulário de classificação opcional envia apenas a classificação, o nome, o e-mail e o comentário que você envia para `https://newoether.com/api/rating`
- Após uma falha, um relatório é armazenado localmente; No próximo lançamento, você pode enviar explicitamente seu rastreamento de pilha, versão de aplicativo/Android, fabricante/modelo do dispositivo, registro de data e hora e tags de diagnóstico limitadas para `https://newoether.com/crash`

Os relatórios de falhas nunca são carregados automaticamente e não contêm texto de conversa, credenciais ou identificadores de dispositivo. O Agora não possui um caminho geral de análise/telemetria.

## Backups e segredos { #backups-and-secrets }

A `.agora` Export é um arquivo ZIP. Se você incluir explicitamente chaves/segredos de API, esses valores não serão criptografados dentro do arquivo. Mantenha esse arquivo privado e exclua cópias de que você não precisa mais.

## Proxy e transporte { #proxy-and-transport }

O proxy de rede configurado abrange o tráfego de cliente HTTP compartilhado, não o SSH direto, a inferência no dispositivo ou a rede de processos em área restrita. TLS e Endpoint Trust ainda são importantes. A criptografia da camada de aplicativo Conch requer uma chave de API; O Conch de tecla em branco usa JSON simples e depende de HTTPS para confidencialidade de transporte.

Revise os URLs de terminal, certificados de servidor, termos do provedor e permissões da ferramenta antes de enviar conteúdos confidenciais.
