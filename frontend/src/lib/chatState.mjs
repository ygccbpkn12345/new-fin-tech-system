export function mergeMessages(history, increment) {
  const byId = new Map(history.map((message) => [message.messageId, message]));
  for (const message of increment) byId.set(message.messageId, message);
  return [...byId.values()].sort((a, b) => a.sequence - b.sequence);
}

// Only recognize stock headings emitted by chat_research, never URLs from model prose.
export function researchSections(content, role) {
  const plain = [{ title: "", links: [], text: content }];
  if (role !== "assistant") return plain;
  const facts = content.split("【模型解读】", 1)[0];
  const headings = Array.from(
    facts.matchAll(
      /^([^\r\n]{1,64}（(\d{6})）)\r?\n\r?\n(?=【(?:行情中心|财务中心|公司研究|公告中心|新闻与政策|产业链研究)】)/gm,
    ),
  );
  if (!headings.length || headings[0].index !== 0) return plain;
  return headings.map((heading, i) => {
    const [, title, code] = heading;
    const start = heading.index + heading[0].length;
    const end = headings[i + 1]?.index;
    const period = facts
      .slice(start, end)
      .match(/【财务中心】\r?\n报告期 (\d{4}-\d{2}-\d{2})/)?.[1];
    return {
      title,
      text: content.slice(start, end),
      links: [
        { label: "行情中心", to: "/market?code=" + code },
        {
          label: "财务中心",
          to: "/finance/" + code + (period ? "?period=" + period : ""),
        },
        { label: "公司研究", to: "/company/" + code },
        { label: "公告中心", to: "/announcements?q=" + code },
        { label: "新闻与政策", to: "/news?code=" + code },
        { label: "产业链研究", to: "/chain/" + code },
      ],
    };
  });
}
