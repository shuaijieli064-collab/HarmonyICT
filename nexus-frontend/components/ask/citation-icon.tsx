/* Ask NEXUS 引用类型图标：按 type 返回静态元素（非渲染期派生组件，符合 react-hooks/static-components）。
 * fact 事实 / source 原文 / event 事件；未知类型回落 SearchX。
 */

import { Clock, Database, FileText, SearchX } from "lucide-react";

export function renderCitationTypeIcon(type: string, size: number) {
  const common = { size, strokeWidth: 1.75, "aria-hidden": true } as const;
  switch (type) {
    case "fact":
      return <Database {...common} />;
    case "source":
      return <FileText {...common} />;
    case "event":
      return <Clock {...common} />;
    default:
      return <SearchX {...common} />;
  }
}
