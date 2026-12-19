# Ambiente isolado { #local-sandbox }

O ambiente PRoot integrado executa comandos do Linux em seu dispositivo. Escolha Alpine, Debian ou Ubuntu; Cada distribuição mantém seu próprio sistema Linux e pacotes instalados.

## Disponibilidade { #availability }

A versão do F-Droid suporta a área de proteção local. As compilações do Google Play não fornecem a execução local do sandbox.

## Escolha e instale uma distribuição { #choose-and-install-a-distribution }

Abra **Configurações → Terminal → Gerenciar sandbox local**. Se o sistema selecionado não estiver instalado, abra **Ambiente → Distribuição** e escolha Alpine, Debian ou Ubuntu. A seleção se aplica imediatamente e é lembrada neste dispositivo. Alpine é o padrão.

Escolher uma distribuição não o baixa. Toque na linha **Instalar** para baixar e instalar o sistema Linux selecionado. Se a instalação falhar, uma mensagem temporária explica o porquê; Use **Instalar** novamente para tentar novamente. Quando o sistema selecionado estiver pronto, as linhas de configuração desaparecerão e o painel mostrará o sistema instalado. Para escolher uma distribuição diferente de um sistema instalado, primeiro reinicie o ambiente atual; Reinicializar exclui esse sistema e seus pacotes.

## Pacotes e arquivos { #packages-and-files }

O painel mostra a distribuição e a versão selecionadas. Instale, remova ou atualize os pacotes por meio dos controles existentes. Sugestões de instalação rápida usam nomes de pacotes dessa distribuição: Alpine usa `apk` e `build-base`, enquanto Debian e Ubuntu usam `apt` e `build-essential`. Os pacotes instalados permanecem com sua distribuição.

Todas as distribuições compartilham `/home/agora`, incluindo anexos e seus arquivos de trabalho. Alternar distribuições não copia ou remove esses arquivos. Programas instalados em uma distribuição, incluindo ambientes virtuais e binários compilados, podem depender dessa distribuição e podem precisar ser instalados novamente para outro.

O painel mostra o uso aproximado de arquivo privado para o sistema Linux selecionado e o diretório inicial compartilhado, incluindo anexos. O armazenamento compartilhado é excluído. Não há uma cota de sandbox de 2 GB aplicada; O espaço disponível depende do armazenamento restante do dispositivo.

**Explorar arquivos** Abre o sandbox no gerenciador de arquivos do sistema. Opcional **Armazenamento compartilhado** O Access expõe os arquivos compartilhados do dispositivo em `/mnt/shared`; Os comandos do sandbox podem ler e modificar esse conteúdo assim que o acesso for concedido.

## Redefinir um ambiente { #reset-an-environment }

**Redefinir ambiente** Exclui apenas o sistema Linux da distribuição selecionada e seus pacotes instalados. Arquivos iniciais compartilhados e outras distribuições permanecem intactas. O sistema excluído não pode ser recuperado por meio de desfazer; Use **Instalar** se você quiser um novo sistema para essa distribuição.

## Limite de segurança { #security-boundary }

PRoot Executa uma terra de usuário do Linux; Ele não fornece um kernel separado ou uma máquina virtual de hardware e não concede root Android. Os comandos são executados com o acesso concedido pelo aplicativo. VPN, DNS privado, portais cativos ou política de plano de fundo do Android podem afetar os downloads e a rede restrita.

Consulte [Chamadas de ferramentas](tools.md) e [Privacidade e segurança](privacy.md).
