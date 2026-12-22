/*
 * The whole of Filet's native surface: list a RAR, extract one entry from it, and send every entry
 * in order.
 *
 * Three functions on purpose. Every line of C here is a line that can corrupt the heap of a file
 * manager that has permission to every file on the phone, so the native side does as little as
 * possible and the decisions stay in Kotlin. It does not decide what an archive is, where a
 * file goes, or what to do when something fails - it answers what it is asked and returns.
 *
 * Paths arrive already resolved by the VFS (rule R3). Nothing here builds a path, joins one,
 * or interprets one beyond handing it to libarchive.
 */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/socket.h>

#include "archive.h"
#include "archive_entry.h"

/* Reading ahead in this size is a compromise between syscalls and a phone's memory. */
#define BLOCK_SIZE (64 * 1024)

/*
 * A cap on how many entries will be reported.
 *
 * Not arbitrary caution: a malformed or hostile archive can describe an unbounded number of
 * entries, and a file manager that walks all of them hangs on a tap. The listing is for a human
 * to look at; past this many, no human is looking.
 */
#define MAX_ENTRIES 200000

/*
 * The file, read from [base] on: byte 0 of what libarchive sees is byte [base] of the file.
 *
 * Bug identified here: a RAR downloaded from some sites arrives with the site's own error text
 * written in front of it, and libarchive looks for the RAR signature at byte 0 only (it scans
 * further for an .exe self-extractor, and then only at 16-byte steps). Such a file opened as an
 * empty folder while WinRAR, which searches for the signature, opened it whole. The search is
 * done in Kotlin (`ArchiveStart`), where it is tested; this only reads from where it pointed.
 * Seeks are shifted by the same amount, so the RAR reader's own seeks land inside the archive.
 */
struct source {
    int fd;
    off_t base;
    char *buffer;
};

static la_ssize_t source_read(struct archive *a, void *data, const void **out) {
    struct source *s = (struct source *) data;
    ssize_t got;
    do {
        got = read(s->fd, s->buffer, BLOCK_SIZE);
    } while (got < 0 && errno == EINTR);
    if (got < 0) {
        archive_set_error(a, errno, "Read error");
        return -1;
    }
    *out = s->buffer;
    return got;
}

static la_int64_t source_skip(struct archive *a, void *data, la_int64_t request) {
    (void) a;
    struct source *s = (struct source *) data;
    off_t from = lseek(s->fd, 0, SEEK_CUR);
    if (from < 0) return 0;
    off_t end = lseek(s->fd, 0, SEEK_END);
    if (end < 0 || lseek(s->fd, from, SEEK_SET) < 0) return 0;
    /* Never past the end: a skip that claims bytes the file does not have hides a cut-short
     * archive, and libarchive's report of it ("truncated") is how the damage is found. */
    off_t to = from + (off_t) request;
    if (to > end) to = end;
    if (lseek(s->fd, to, SEEK_SET) < 0) return 0;
    return (la_int64_t) (to - from);
}

static la_int64_t source_seek(struct archive *a, void *data, la_int64_t offset, int whence) {
    struct source *s = (struct source *) data;
    off_t at;
    switch (whence) {
        case SEEK_SET: at = lseek(s->fd, s->base + (off_t) offset, SEEK_SET); break;
        case SEEK_CUR: at = lseek(s->fd, (off_t) offset, SEEK_CUR); break;
        case SEEK_END: at = lseek(s->fd, (off_t) offset, SEEK_END); break;
        default: return ARCHIVE_FATAL;
    }
    if (at < 0) {
        archive_set_error(a, errno, "Seek error");
        return ARCHIVE_FATAL;
    }
    return (la_int64_t) (at - s->base);
}

static int source_close(struct archive *a, void *data) {
    (void) a;
    struct source *s = (struct source *) data;
    if (s == NULL) return ARCHIVE_OK;
    if (s->fd >= 0) close(s->fd);
    free(s->buffer);
    free(s);
    return ARCHIVE_OK;
}

/*
 * Open [path] for reading from [base]. On failure returns NULL and, when [why] is given, the
 * reason in words (libarchive's own when it got that far), copied before the archive is freed.
 */
static struct archive *open_rar(const char *path, const char *passphrase, jlong base,
                                char *why, size_t why_size) {
    if (why != NULL && why_size > 0) why[0] = '\0';
    struct archive *a = archive_read_new();
    if (a == NULL) return NULL;

    /*
     * Only the two RAR readers are enabled, even though only these were compiled in. Saying so
     * explicitly means a future build that adds a format does not silently start handling it
     * through this path - the Kotlin side has its own reader for every other format and two
     * implementations disagreeing about one file is worse than either.
     */
    archive_read_support_format_rar(a);
    archive_read_support_format_rar5(a);
    archive_read_support_filter_none(a);

    if (passphrase != NULL && passphrase[0] != '\0') {
        archive_read_add_passphrase(a, passphrase);
    }

    struct source *s = (struct source *) calloc(1, sizeof(struct source));
    char *buffer = (char *) malloc(BLOCK_SIZE);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (s == NULL || buffer == NULL || fd < 0 || lseek(fd, (off_t) base, SEEK_SET) < 0) {
        if (why != NULL && fd < 0) snprintf(why, why_size, "%s", strerror(errno));
        if (fd >= 0) close(fd);
        free(buffer);
        free(s);
        archive_read_free(a);
        return NULL;
    }
    s->fd = fd;
    s->base = (off_t) base;
    s->buffer = buffer;

    archive_read_set_read_callback(a, source_read);
    archive_read_set_skip_callback(a, source_skip);
    archive_read_set_seek_callback(a, source_seek);
    archive_read_set_close_callback(a, source_close);
    archive_read_set_callback_data(a, s);
    if (archive_read_open1(a) != ARCHIVE_OK) {
        if (why != NULL) {
            const char *e = archive_error_string(a);
            snprintf(why, why_size, "%s", e != NULL ? e : "not a RAR archive");
        }
        /* archive_read_free runs the close callback, which frees the source. */
        archive_read_free(a);
        return NULL;
    }
    return a;
}

/** Why reading stopped, in the same wire format as an entry: `!` where isDir goes, then words. */
static jstring stop_line(JNIEnv *env, const char *why) {
    char line[600];
    snprintf(line, sizeof(line), "!\t0\t0\t-\t%s", (why != NULL && why[0] != '\0') ? why : "unreadable");
    return (*env)->NewStringUTF(env, line);
}

/** Throw nothing, return NULL. A failure here is "this is not a readable RAR", not a crash. */
static jstring describe(JNIEnv *env, struct archive_entry *entry, int damaged) {
    const char *name = archive_entry_pathname_utf8(entry);
    if (name == NULL) name = archive_entry_pathname(entry);
    if (name == NULL) return NULL;

    /*
     * One tab-separated line per entry: isDir, size, mtime, flags, name. Flags is `d` for an
     * entry whose data does not reach its end (the archive is cut short or broken inside it),
     * `-` otherwise.
     *
     * A flat string rather than a Java object built field by field across the JNI boundary.
     * Constructing objects from C means a local reference per field and a table that overflows
     * quietly at a few hundred entries; a string array is one reference each and the parsing is
     * four lines of Kotlin. The name goes LAST because it is the only field that can contain a
     * tab, so the split is bounded and a hostile filename cannot shift the other columns.
     */
    char header[96];
    snprintf(header, sizeof(header), "%d\t%lld\t%lld\t%s\t",
             archive_entry_filetype(entry) == AE_IFDIR ? 1 : 0,
             (long long) archive_entry_size(entry),
             (long long) archive_entry_mtime(entry),
             damaged ? "d" : "-");

    size_t header_len = strlen(header);
    size_t name_len = strlen(name);
    char *line = (char *) malloc(header_len + name_len + 1);
    if (line == NULL) return NULL;
    memcpy(line, header, header_len);
    memcpy(line + header_len, name, name_len + 1);

    jstring out = (*env)->NewStringUTF(env, line);
    free(line);
    return out;
}

JNIEXPORT jobjectArray JNICALL
Java_dev_niccc2007_filet_vfs_provider_RarNative_nativeList(
    JNIEnv *env, jclass clazz, jstring jpath, jstring jpassphrase, jlong base) {
    (void) clazz;

    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return NULL;
    const char *passphrase = jpassphrase == NULL
        ? NULL : (*env)->GetStringUTFChars(env, jpassphrase, NULL);

    char why[512];
    struct archive *a = open_rar(path, passphrase, base, why, sizeof(why));
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (jpassphrase != NULL) (*env)->ReleaseStringUTFChars(env, jpassphrase, passphrase);
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    if (a == NULL) {
        /* Not an empty array: an archive that cannot be opened is not an empty archive, and
         * reporting it as one is what put "Folder is empty" on a damaged RAR. */
        jobjectArray only = (*env)->NewObjectArray(env, 1, string_class, NULL);
        if (only != NULL) (*env)->SetObjectArrayElement(env, only, 0, stop_line(env, why));
        return only;
    }

    /*
     * Collected into a growing C array first, then copied into one Java array.
     *
     * The obvious alternative - a Java ArrayList built as we go - needs a method call and a
     * local reference per entry across the boundary, and JNI's local reference table is small.
     * This way there is exactly one Java allocation, sized once the count is known.
     */
    size_t capacity = 64;
    size_t count = 0;
    jstring *lines = (jstring *) malloc(capacity * sizeof(jstring));
    if (lines == NULL) {
        archive_read_free(a);
        return NULL;
    }

    /*
     * ARCHIVE_WARN is a header read with something odd about it (a name that did not convert,
     * an attribute not understood): the entry is real and is listed. Stopping at the first one,
     * as this loop used to, listed nothing for an archive whose first entry carried a warning.
     * Only FATAL ends the listing, and then what was read so far is kept and the reason follows
     * it, so a cut-short archive still lists every entry before the cut.
     */
    struct archive_entry *entry;
    char stopped[512];
    stopped[0] = '\0';
    for (;;) {
        if (count >= MAX_ENTRIES) break;
        int r = archive_read_next_header(a, &entry);
        if (r == ARCHIVE_EOF) break;
        if (r == ARCHIVE_RETRY) continue;
        if (r < ARCHIVE_WARN) {
            const char *e = archive_error_string(a);
            snprintf(stopped, sizeof(stopped), "%s", e != NULL ? e : "damaged");
            break;
        }
        /* Headers only; the data is read on demand by nativeExtract. A skip that fails means
         * this entry's data does not reach its end: it is listed, and marked. */
        int skipped = archive_read_data_skip(a);
        jstring line = describe(env, entry, skipped < ARCHIVE_WARN);
        if (line == NULL) continue;
        /* +1 keeps a slot free for the line saying why reading stopped. */
        if (count + 1 >= capacity) {
            size_t next = capacity * 2;
            jstring *grown = (jstring *) realloc(lines, next * sizeof(jstring));
            if (grown == NULL) break;
            lines = grown;
            capacity = next;
        }
        lines[count++] = line;
    }
    archive_read_free(a);
    if (stopped[0] != '\0') {
        jstring line = stop_line(env, stopped);
        if (line != NULL) lines[count++] = line;
    }

    jobjectArray out = (*env)->NewObjectArray(env, (jsize) count, string_class, NULL);
    if (out != NULL) {
        for (size_t i = 0; i < count; i++) {
            (*env)->SetObjectArrayElement(env, out, (jsize) i, lines[i]);
        }
    }
    for (size_t i = 0; i < count; i++) (*env)->DeleteLocalRef(env, lines[i]);
    free(lines);
    return out;
}

JNIEXPORT jlong JNICALL
Java_dev_niccc2007_filet_vfs_provider_RarNative_nativeExtract(
    JNIEnv *env, jclass clazz, jstring jpath, jstring jentry, jint fd, jstring jpassphrase, jlong base) {
    (void) clazz;

    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return -1;
    const char *wanted = (*env)->GetStringUTFChars(env, jentry, NULL);
    const char *passphrase = jpassphrase == NULL
        ? NULL : (*env)->GetStringUTFChars(env, jpassphrase, NULL);

    struct archive *a = open_rar(path, passphrase, base, NULL, 0);
    jlong written = -1;

    if (a != NULL) {
        struct archive_entry *entry;
        int r;
        while ((r = archive_read_next_header(a, &entry)) == ARCHIVE_OK || r == ARCHIVE_WARN) {
            const char *name = archive_entry_pathname_utf8(entry);
            if (name == NULL) name = archive_entry_pathname(entry);
            if (name == NULL || strcmp(name, wanted) != 0) {
                archive_read_data_skip(a);
                continue;
            }

            /*
             * Written to a file descriptor handed in from Kotlin, never to a path built here.
             *
             * That is R3 in C: the caller has already decided where this goes and opened it.
             * A native function that takes a destination PATH is a native function that can be
             * talked into writing outside the folder the user chose - which is the classic
             * archive traversal bug, and the classic way an archive tool becomes an exploit.
             */
            /*
             * A data error part way returns -2 - (bytes written so far), not -1: what came out
             * before the damage is real and is kept, as 7-Zip keeps it and as WinRAR does with
             * "keep broken files", and the caller says which file was cut short. -1 stays "not
             * found or not opened".
             */
            written = 0;
            int broken = 0;
            char buffer[BLOCK_SIZE];
            for (;;) {
                ssize_t got = archive_read_data(a, buffer, sizeof(buffer));
                if (got == 0) break;
                if (got == ARCHIVE_WARN || got == ARCHIVE_RETRY) continue;
                if (got < 0) { broken = 1; break; }
                ssize_t left = got;
                char *from = buffer;
                while (left > 0) {
                    ssize_t put = write(fd, from, (size_t) left);
                    if (put <= 0) {
                        if (errno == EINTR) continue;
                        written = -1;
                        break;
                    }
                    from += put;
                    left -= put;
                }
                if (written < 0) break;
                written += got;
            }
            if (broken && written >= 0) written = -2 - written;
            break;
        }
        archive_read_free(a);
    }

    (*env)->ReleaseStringUTFChars(env, jpath, path);
    (*env)->ReleaseStringUTFChars(env, jentry, wanted);
    if (jpassphrase != NULL) (*env)->ReleaseStringUTFChars(env, jpassphrase, passphrase);
    return written;
}

/*
 * Every entry, front to back in one pass, into one end of a local socket pair.
 *
 * A RAR is usually solid: getting at entry 90 decompresses the 89 before it, so asking for them
 * one at a time with nativeExtract does that work over and over. Here the archive is opened once
 * and the other end reads as fast, or as far, as it wants.
 *
 * What goes down the socket, every number four bytes with the largest part first:
 *
 *     F n name    a file starts; n is at most MAX_NAME
 *     D n bytes   some of its data; n is at most BLOCK_SIZE and never 0
 *     E           it ended whole
 *     B n words   it broke off here, and why
 *     N           nothing yet: still passing files already sent
 *     Z           the end of the archive
 *     X n words   the archive broke between files, and why
 *
 * No size out of a header is sent or trusted: a file is as long as the data that came. The data is
 * sent even for files nobody wants, so the other end going away is noticed within one block.
 *
 * A socket and not a pipe, because writing to a pipe nobody reads raises SIGPIPE, which can end
 * the process. MSG_NOSIGNAL makes it an ordinary error, for this call alone.
 */
#define MAX_NAME (16 * 1024)

/*
 * How often one archive is opened again after a broken file.
 *
 * After an error inside a file libarchive's RAR5 reader hands out every later file broken as well,
 * though in an ordinary archive only the one is. Opened again and moved past it, the rest reads
 * whole. In a solid archive what follows a break is lost anyway, and that costs a pass each time.
 */
#define MAX_REOPENS 8

/* How often in a row libarchive may ask to be called again before the file is called broken. */
#define MAX_RETRIES 32

/** All of [size] bytes, or 0 once the other end has gone. */
static int send_all(int fd, const void *data, size_t size) {
    const char *from = (const char *) data;
    while (size > 0) {
        ssize_t put = send(fd, from, size, MSG_NOSIGNAL);
        if (put < 0 && errno == EINTR) continue;
        if (put <= 0) return 0;
        from += put;
        size -= (size_t) put;
    }
    return 1;
}

static int send_frame(int fd, char kind, const void *data, size_t size) {
    unsigned char head[5] = {
        (unsigned char) kind, (unsigned char) (size >> 24), (unsigned char) (size >> 16),
        (unsigned char) (size >> 8), (unsigned char) size,
    };
    return send_all(fd, head, sizeof(head)) && (size == 0 || send_all(fd, data, size));
}

enum { GONE, WHOLE, BROKEN };

/** One file's data. */
static int send_entry(struct archive *a, int fd, char *buffer) {
    int again = 0;
    for (;;) {
        ssize_t got = archive_read_data(a, buffer, BLOCK_SIZE);
        if (got == 0) return send_all(fd, "E", 1) ? WHOLE : GONE;
        if ((got == ARCHIVE_WARN || got == ARCHIVE_RETRY) && ++again <= MAX_RETRIES) continue;
        if (got < 0 || got > BLOCK_SIZE) {
            const char *why = archive_error_string(a);
            if (why == NULL) why = "damaged";
            return send_frame(fd, 'B', why, strnlen(why, 500)) ? BROKEN : GONE;
        }
        again = 0;
        if (!send_frame(fd, 'D', buffer, (size_t) got)) return GONE;
    }
}

/** The next header read, or 0 at the end or a break; [why] is then empty or says which. */
static int next_entry(struct archive *a, struct archive_entry **entry, char *why, size_t why_size) {
    why[0] = '\0';
    for (int again = 0; ; again++) {
        int r = archive_read_next_header(a, entry);
        if (r == ARCHIVE_OK || r == ARCHIVE_WARN) return 1;
        if (r == ARCHIVE_EOF) return 0;
        if (r == ARCHIVE_RETRY && again < MAX_RETRIES) continue;
        const char *e = archive_error_string(a);
        snprintf(why, why_size, "%s", e != NULL ? e : "damaged");
        return 0;
    }
}

/**
 * Sends the files after the first [*seen] entries, counting them on. 1 to be called again on the
 * archive opened anew, after a broken file; 0 when there is nothing more to say.
 */
static int send_from(struct archive *a, int fd, char *buffer, int *seen) {
    struct archive_entry *entry;
    char why[512];
    int at = 0;
    while (at < MAX_ENTRIES) {
        if (!next_entry(a, &entry, why, sizeof(why))) {
            if (why[0] != '\0') send_frame(fd, 'X', why, strlen(why));
            else send_all(fd, "Z", 1);
            return 0;
        }
        if (at++ < *seen) {
            archive_read_data_skip(a);
            if (!send_all(fd, "N", 1)) return 0;
            continue;
        }
        *seen = at;
        if (archive_entry_filetype(entry) == AE_IFDIR) continue;
        const char *name = archive_entry_pathname_utf8(entry);
        if (name == NULL) name = archive_entry_pathname(entry);
        size_t size = name == NULL ? 0 : strnlen(name, MAX_NAME + 1);
        /* A name that is missing or absurd is sent empty: its data still has to be passed. */
        if (size > MAX_NAME) size = 0;
        if (!send_frame(fd, 'F', name, size)) return 0;
        int sent = send_entry(a, fd, buffer);
        if (sent == GONE) return 0;
        if (sent == BROKEN) return 1;
    }
    send_all(fd, "Z", 1);
    return 0;
}

JNIEXPORT void JNICALL
Java_dev_niccc2007_filet_vfs_provider_RarNative_nativeStream(
    JNIEnv *env, jclass clazz, jstring jpath, jint fd, jlong base) {
    (void) clazz;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return;
    char *buffer = (char *) malloc(BLOCK_SIZE);
    int seen = 0;
    for (int opened = 0; buffer != NULL; opened++) {
        char why[512];
        if (opened > MAX_REOPENS) {
            const char *enough = "too much of it is damaged";
            send_frame(fd, 'X', enough, strlen(enough));
            break;
        }
        struct archive *a = open_rar(path, NULL, base, why, sizeof(why));
        if (a == NULL) {
            send_frame(fd, 'X', why, strnlen(why, sizeof(why)));
            break;
        }
        int more = send_from(a, fd, buffer, &seen);
        archive_read_free(a);
        if (!more) break;
    }
    free(buffer);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
}

/** Whether this file is a RAR at all, without listing it. Cheap, and used by the format probe. */
JNIEXPORT jboolean JNICALL
Java_dev_niccc2007_filet_vfs_provider_RarNative_nativeCanRead(
    JNIEnv *env, jclass clazz, jstring jpath) {
    (void) clazz;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return JNI_FALSE;

    struct archive *a = open_rar(path, NULL, 0, NULL, 0);
    jboolean ok = JNI_FALSE;
    if (a != NULL) {
        struct archive_entry *entry;
        /*
         * Reading one header, not just opening. `archive_read_open_filename` succeeds on
         * anything openable; it is the first header that proves the bytes are RAR. An
         * encrypted-header archive fails here and is reported as unreadable, which is the
         * truthful answer until a passphrase is supplied.
         */
        int r = archive_read_next_header(a, &entry);
        ok = (r == ARCHIVE_OK || r == ARCHIVE_WARN) ? JNI_TRUE : JNI_FALSE;
        archive_read_free(a);
    }
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return ok;
}
