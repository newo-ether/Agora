# Shell remoto (Conch) { #remote-shell }

Abrir **Configurações → Terminal** para configurar os dispositivos Conch ou SSH usados pelas Ferramentas Agentic. Dê a cada dispositivo um nome exclusivo e selecione Salvar para criá-lo. Os nomes ignoram os espaços em branco e o caso ao redor; `Local Sandbox` é reservado para o sandbox no dispositivo. Nomes duplicados não podem ser salvos. Deixar um novo editor sem salvar não cria nenhum dispositivo.

## Conch { #conch }

Configure o URL do servidor, a chave de API opcional e a política de confirmação de comando. Com uma chave de API, o Agora busca a chave pública assinada do servidor, deriva uma chave compartilhada efêmera e envia solicitações AES-GCM autenticadas. Com uma chave em branco, a carga útil do aplicativo é JSON simples e a confidencialidade do transporte depende do HTTPS.

Os comandos de primeiro plano são criados como trabalhos de servidor duráveis e aguardados por um período limitado. Se a espera expirar, o comando não será eliminado ou reproduzido: Agora retorna um `job_id` que pode ser inspecionado, aguardado, parado e reconhecido posteriormente. Conch As ferramentas também suportam leitura, gravação, edição, glob, grep e visualização remotas remotas.

## Transferências de arquivos { #file-transfers }

`file_transfer` Copia um arquivo binário ou de texto regular entre os dispositivos locais e Conch, entre dois dispositivos Conch ou para outro caminho no mesmo dispositivo. Especifique `source_server`, `source_path`, `destination_server` e `destination_path` explicitamente. Os dispositivos SSH não são suportados. A origem é mantida, o pai de destino já deve existir e os arquivos são limitados a 1 GiB.

Substituir os padrões como false. O Agora verifica a origem antes do upload e, em seguida, verifica o arquivo de preparo de destino privado antes de publicá-lo atomicamente. Os sistemas de arquivos sem a operação de substituição ou substituição atômica exigida falham explicitamente. O resultado contém nomes de servidores, caminhos, contagem de bytes e ambos os hashes SHA-256; Os bytes de arquivo não entram no contexto do modelo. As regras de confirmação de destino existentes se aplicam.

Os dispositivos Conch precisam dos terminais de transferência; Um servidor mais antigo retorna um erro de atualização exigida. As respostas perdidas do upload ou do commit são verificadas por meio do status de transferência e nunca são reproduzidas cegamente. Se o status não estiver disponível, inspecione o destino antes de tentar novamente. O cancelamento remove o preparo não publicado quando alcançável; Uma publicação concluída continua sendo um arquivo completo. Conch expira o teste de presa abandonada após 15 minutos ociosos e limpa a preparação gravada após a reinicialização. O processo de morte do App App pode deixar arquivos temporários locais; As transferências não são retomadas nas reinicializações.

## SSH { #ssh }

Configure o host, a porta e o nome de usuário e escolha a autenticação de senha ou selecione **Chave privada** e **Importar chave privada** para importar um arquivo com no máximo 256 kibs. Para uma chave criptografada, insira sua senha. Use **Verificar e fixar a chave do host** para revisar a impressão digital do servidor e selecione **Salvar** para armazenar o dispositivo e as credenciais. Uma vez fixados, as conexões posteriores devem corresponder à chave do host. As credenciais são armazenadas criptografadas no dispositivo. Configurações estruturais As exportações excluem senhas, chaves privadas e senhas de chaves; Os backups nativos `.agora` os incluem apenas com a opção Explícita de Include em Segredos. O transporte direto SSH é separado do proxy HTTP compartilhado da Agora.

## Confirmação { #confirmation }

Os comandos podem exigir confirmação ou ser sempre permitidos por servidor configurado. Trate os dois tipos de shell como recursos de alta confiança: as permissões da conta remota definem o que o modelo pode mudar.

Consulte [Chamadas de ferramentas](tools.md), [Proxy de rede](proxy.md) e [Privacidade e segurança](privacy.md).
