package io.github.trysac.kmp_local_first_store

/** Last value and version known to be on the server. */
internal data class BaseInfo(
    val version: Long,
    val value: String?,
)

/** Length-prefixed encoding of nullable string fields. */
internal object Codec {
    private const val NULL_MARK = "n;"

    fun corrupt(): StoreException = StoreException("storage_corrupt", "stored record is malformed")

    fun encode(fields: List<String?>): String =
        buildString {
            for (field in fields) {
                if (field == null) {
                    append(NULL_MARK)
                } else {
                    append(field.length).append(':').append(field)
                }
            }
        }

    fun decode(text: String): List<String?> {
        val fields = ArrayList<String?>()
        var index = 0
        while (index < text.length) {
            if (text.startsWith(NULL_MARK, index)) {
                fields.add(null)
                index += NULL_MARK.length
            } else {
                val colon = text.indexOf(':', index)
                val length = if (colon < 0) -1 else text.substring(index, colon).toIntOrNull() ?: -1
                if (length < 0 || length > text.length - colon - 1) {
                    throw corrupt()
                }
                fields.add(text.substring(colon + 1, colon + 1 + length))
                index = colon + 1 + length
            }
        }
        return fields
    }
}

/** Encoding of operations and base records. */
internal object OpCodec {
    private const val FIELD_COUNT = 8

    fun encode(operation: Operation): String =
        Codec.encode(
            listOf(
                operation.id,
                operation.type.name,
                operation.value,
                operation.idempotencyKey,
                operation.baseVersion.toString(),
                operation.sequence.toString(),
                operation.attempts.toString(),
                operation.notBefore.toString(),
            ),
        )

    fun decode(text: String): Operation {
        val fields = Codec.decode(text)
        if (fields.size != FIELD_COUNT) {
            throw Codec.corrupt()
        }
        val parts = fields.iterator()
        return Operation(
            id = required(parts.next()),
            type = typeOf(required(parts.next())),
            value = parts.next(),
            idempotencyKey = required(parts.next()),
            baseVersion = number(parts.next()),
            sequence = number(parts.next()),
            attempts = number(parts.next()).toInt(),
            notBefore = number(parts.next()),
        )
    }

    fun encodeBase(base: BaseInfo): String = Codec.encode(listOf(base.version.toString(), base.value))

    fun decodeBase(text: String): BaseInfo {
        val fields = Codec.decode(text)
        if (fields.size != 2) {
            throw Codec.corrupt()
        }
        return BaseInfo(number(fields[0]), fields[1])
    }

    private fun required(field: String?): String = field ?: throw Codec.corrupt()

    private fun number(field: String?): Long = required(field).toLongOrNull() ?: throw Codec.corrupt()

    private fun typeOf(name: String): OperationType =
        OperationType.entries.firstOrNull { it.name == name } ?: throw Codec.corrupt()
}
