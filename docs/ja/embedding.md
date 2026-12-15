# 埋め込みと RAG { #embedding-rag }

モデルの埋め込みは、会話テキストをセマンティック カンバセーション検索で使用するベクトルに変換します。**設定 → 会話検索**で構成します。

## プロバイダーとプリセット { #providers-and-presets }

現在利用可能なプリセットには次のものがあります。

- OpenAI: `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- ミストラル: `mistral-embed`
- Voyage AI: `voyage-3-large`、`voyage-3-lite`、`voyage-code-3`
- SiliconFlow: `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter: OpenAI の埋め込みモデル ルート
- Ollama、ローカル埋め込みモデル、またはカスタム エンドポイント

リモート埋め込みでは、選択したプロバイダーに設定された資格情報とベース URL を使用します。したがって、埋め込みのために送信されたテキストは、そのプロバイダーのデバイスを残します。ローカルの埋め込みは、デバイス上でのままです。

## RAGコントロール { #rag-controls }

- コンテキスト範囲: 4 ～ 32 の会話ステップ。4 のステップ
- 結果のカウント: 5 ～ 30、5 のステップ
- 類似度のしきい値: 0 ～ 1 (デフォルト 0.5)

埋め込みモデルを変更すると、結果が完了する前に、既存のインデックス付きコンテンツを再度埋め込む必要がある場合があります。[会話の検索](search.md)と[プライバシーとセキュリティ](privacy.md)を参照。
