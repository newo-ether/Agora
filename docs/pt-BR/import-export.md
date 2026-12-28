# Importar e exportar { #import-export }

Abra **Configurações → Controle de dados** para transferir seus dados ou fazer uma cópia de segurança.

## Agora Arquivos { #agora-archives }

Um arquivo `.agora` é um arquivo ZIP com versão (atualmente no formato versão 6). Dependendo das categorias selecionadas, ele pode conter:

- conversas, corridas, mensagens, tarefas, loops e dados de gráficos relacionados;
- anexos, mídia de ferramentas e rascunho de mídia;
- Memória ativa, memórias salvas e habilidades;
- prompts do sistema;
- Configurações do aplicativo e uma fonte personalizada importada;
- Chaves da API do provedor e outros segredos, somente quando explicitamente selecionado.

!!! warning "Proteja os arquivos que contêm segredos"
    Os segredos incluídos são armazenados não criptografados dentro do arquivo. Armazene e transfira esse arquivo com a mesma atenção que as credenciais originais.

Antes de uma importação nativa, o Agora carrega uma prévia e lista as categorias presentes. Escolha **Mesclar**, **Substituir** ou **Ignorar** de forma independente para conversas, memórias, prompts do sistema, configurações e teclas de API. Uma versão de arquivo que o aplicativo instalado não oferece suporte exibe um erro e desativa a confirmação de importação.

Carregamento, importação e exportação do Native Preview Use caixas de diálogo de progresso circular não canceláveis rotuladas **Carregando…**, **Importando…** e **Exportando…** respectivamente.

## Importações ChatGPT e Claude { #chatgpt-and-claude-imports }

Os arquivos ZIP de exportação do ChatGPT e do Claude podem ser importados diretamente. Visualize a exportação e escolha quais conversas importar.

- **Mesclar** Mantém outras conversas existentes e importa as conversas selecionadas.
- **Substituir** Exclui todas as conversas existentes e mantém apenas as conversas importadas selecionadas. Agora mostra uma segunda confirmação destrutiva antes de começar.

Essas importações usam uma caixa de diálogo de progresso linear baseada em porcentagem não cancelável. Os registros de anexos do Claude podem conter metadados sem os bytes de anexo originais, dependendo da exportação de origem.

## Backup automático { #automatic-backup }

O WorkManager pode criar backups periódicos com um destino selecionado, programação, conjunto de categorias e política de retenção. O agendamento de plano de fundo do Android é o melhor esforço; A política de bateria e o acesso ao armazenamento podem afetar o tempo.

Veja [Privacidade e segurança](privacy.md).
