/* Cross-platform static libssh2 1.11.1 configuration for CrossDesk (OpenSSL 3 backend).
 * Targets: macOS (arm64/x64), iOS (arm64), Android (arm64), Linux (x64/arm64), Windows (x64).
 */
#ifndef CROSSDESK_LIBSSH2_CONFIG_H
#define CROSSDESK_LIBSSH2_CONFIG_H

#ifndef LIBSSH2_OPENSSL
#define LIBSSH2_OPENSSL 1
#endif

#if defined(_WIN32)
#define HAVE_SELECT 1
#define HAVE_SNPRINTF 1
#define HAVE_FIONBIO 1
#if defined(_MSC_VER)
#define HAVE_INTTYPES_H 1
#define HAVE_STRTOLL 1
#define HAVE_STRTOI64 1
#else
#ifndef _DEFAULT_SOURCE
#define _DEFAULT_SOURCE 1
#endif
#ifndef _GNU_SOURCE
#define _GNU_SOURCE 1
#endif
#define HAVE_UNISTD_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_SYS_TIME_H 1
#define HAVE_GETTIMEOFDAY 1
#define HAVE_STRTOLL 1
#endif
#else
#ifndef _DEFAULT_SOURCE
#define _DEFAULT_SOURCE 1
#endif
#ifndef _GNU_SOURCE
#define _GNU_SOURCE 1
#endif
#define HAVE_UNISTD_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_SYS_SELECT_H 1
#define HAVE_SYS_UIO_H 1
#define HAVE_SYS_SOCKET_H 1
#define HAVE_SYS_IOCTL_H 1
#define HAVE_SYS_TIME_H 1
#define HAVE_SYS_UN_H 1
#define HAVE_ARPA_INET_H 1
#define HAVE_NETINET_IN_H 1
#define HAVE_GETTIMEOFDAY 1
#define HAVE_STRTOLL 1
#define HAVE_SNPRINTF 1
#define HAVE_POLL 1
#define HAVE_SELECT 1
#define HAVE_O_NONBLOCK 1
#endif

#endif /* CROSSDESK_LIBSSH2_CONFIG_H */
