# Proxy de rede { #network-proxy }

Abrir **Configurações → Proxy de rede** para rotear o tráfego de cliente HTTP compartilhado do Agora por meio de um proxy configurado.

## Âmbito { #scope }

O proxy pode afetar as solicitações do provedor, sincronização do modelo, pesquisa na web, MCP por HTTP, verificações de atualização e relatórios explicitamente enviados de classificação/crash quando esses caminhos usam o cliente compartilhado. Ele não faz proxy de forma transparente:

- Conexões SSH diretas
- Inferência local de lhama.cpp
- Processos e rede dentro da caixa de areia Alpine

O destino ainda pode ver metadados de tráfego e o operador de proxy pode observar o tráfego de acordo com a criptografia do transporte.

## Autenticação e desvio { #authentication-and-bypass }

Configure o tipo de proxy, o host, a porta, o nome de usuário/senha opcional e as regras de bypass aceitas pela interface do usuário. Teste a rota antes de confiar nela. Uma senha de proxy é incluída em uma exportação do Agora somente se a categoria Segredos/chave de API estiver explicitamente selecionada.

Veja [Privacidade e segurança](privacy.md).
