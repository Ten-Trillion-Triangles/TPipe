#include "graalvm_abi.h"

/* Java long is always 64 bits, including when the public C header is compiled
 * for Windows LLP64 where C long is only 32 bits. Keep representative value,
 * handle-return, and handle-argument entrypoints fixed-width in the header. */
typedef int64_t (*tpipe_i64_handle_getter)(graal_isolatethread_t*, tpipe_handle_t);
typedef int64_t (*tpipe_i64_json_factory)(graal_isolatethread_t*, const char*);
typedef int64_t (*tpipe_i64_handle_operation)(graal_isolatethread_t*, int64_t, int);

_Static_assert(_Generic(&TPipe_Pipe_getPipeTimeout,
                        tpipe_i64_handle_getter: 1,
                        default: 0),
               "Java Long value getter must use a fixed-width 64-bit C type");
_Static_assert(_Generic(&TPipe_TraceServerConfig_createJson,
                        tpipe_i64_json_factory: 1,
                        default: 0),
               "handle factory must preserve all 64 handle bits");
_Static_assert(_Generic(&TPipe_TraceServer_startConfig,
                        tpipe_i64_handle_operation: 1,
                        default: 0),
               "Java Long handle parameters and returns must remain 64-bit");

