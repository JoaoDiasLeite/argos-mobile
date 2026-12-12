/* Minimal stand-in for Samba's libreplace, enough to build talloc.c alone. */
#ifndef ARGOS_TALLOC_REPLACE_H
#define ARGOS_TALLOC_REPLACE_H
#include <errno.h>
#include <limits.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#define _PUBLIC_ __attribute__((visibility("default")))
#define PRINTF_ATTRIBUTE(a, b) __attribute__((format(printf, a, b)))
#define HAVE_VA_COPY 1
#define HAVE_CONSTRUCTOR_ATTRIBUTE 1
#define HAVE_INTPTR_T 1
#define TALLOC_BUILD_VERSION_MAJOR 2
#define TALLOC_BUILD_VERSION_MINOR 4
#define TALLOC_BUILD_VERSION_RELEASE 2
#ifndef MIN
#define MIN(a, b) ((a) < (b) ? (a) : (b))
#endif
#ifndef MAX
#define MAX(a, b) ((a) > (b) ? (a) : (b))
#endif
#define discard_const_p(type, ptr) ((type *)((uintptr_t)(ptr)))
#endif
