package sk.awantech.stem.core.wire

/** Names of the server's RPC calls and push events. */
object Channels {
    // Calls
    const val CHATS_LIST = "chats:list"
    const val CHATS_HISTORY = "chats:history"
    const val CHATS_OPEN = "chats:open"
    const val CHATS_DELETE = "chats:delete"
    const val CHATS_SET_FOLDER = "chats:setFolder"
    const val CHATS_SET_FORMAT = "chats:setFormat"
    const val CHATS_QUEUE_LIST = "chats:queueList"
    const val CHATS_ENQUEUE = "chats:enqueue"
    const val CHATS_QUEUE_UPDATE = "chats:queueUpdate"
    const val CHATS_QUEUE_REMOVE = "chats:queueRemove"
    const val CHATS_QUEUE_TAKE = "chats:queueTake"
    const val CHATS_QUEUE_SEND = "chats:queueSend"
    const val CHATS_QUEUE_STEER = "chats:queueSteer"
    const val BACKEND_START_TURN = "backend:startTurn"
    const val BACKEND_INTERRUPT_TURN = "backend:interruptTurn"
    const val BACKEND_LIST_MODELS = "backend:listModels"
    const val INBOX_SET_READ = "inbox:setRead"
    const val INBOX_SET_ARCHIVED = "inbox:setArchived"
    const val EXEC_RESOLVE_APPROVAL = "exec:resolveApproval"
    const val SETTINGS_GET = "settings:get"
    const val SETTINGS_UPDATE_DEFAULTS = "settings:updateDefaults"
    const val SETTINGS_UPDATE_WEB_SEARCH = "settings:updateWebSearch"
    const val DEVICES_REVOKE = "devices:revoke"
    const val MEMORY_ADD_NOTE = "memory:addNote"
    const val SKILLS_LEARN = "skills:learn"

    // Pushes
    const val BACKEND_EVENT = "backend:event"
    const val CHATS_CHANGED = "chats:changed"
    const val CHATS_QUEUE_CHANGED = "chats:queueChanged"
    const val EXEC_APPROVAL_REQUEST = "exec:approvalRequest"
    const val EXEC_APPROVAL_RESOLVED = "exec:approvalResolved"
    const val MCP_ADMIN_APPROVAL = "mcp:adminApproval"
    const val MCP_ADMIN_APPROVAL_RESOLVED = "mcp:adminApprovalResolved"
    const val INSTRUCTIONS_APPROVAL_REQUEST = "instructions:approvalRequest"
    const val INSTRUCTIONS_APPROVAL_RESOLVED = "instructions:approvalResolved"
    const val SKILLS_APPROVAL_REQUEST = "skills:approvalRequest"
    const val SKILLS_APPROVAL_RESOLVED = "skills:approvalResolved"
}
