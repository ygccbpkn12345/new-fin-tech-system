export function mergeMessages(history, increment) {
  const byId = new Map(history.map((message) => [message.messageId, message]));
  for (const message of increment) byId.set(message.messageId, message);
  return [...byId.values()].sort((a, b) => a.sequence - b.sequence);
}
