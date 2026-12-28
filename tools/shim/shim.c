#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <net/if.h>
#include <ifaddrs.h>
#include <netinet/in.h>
#include <unistd.h>

static char *xstrdup(const char *s) {
    size_t n = strlen(s) + 1;
    char *p = malloc(n);
    if (p) memcpy(p, s, n);
    return p;
}

ssize_t preadv(int fd, const struct iovec *iov, int iovcnt, off_t offset) {
    size_t total = 0;
    for (int i = 0; i < iovcnt; i++) {
        uint8_t *p = (uint8_t *)iov[i].iov_base;
        size_t len = iov[i].iov_len;
        while (len > 0) {
            ssize_t n = pread(fd, p, len, offset + (off_t)total);
            if (n < 0) {
                if (errno == EINTR) continue;
                return total ? (ssize_t)total : -1;
            }
            if (n == 0) return (ssize_t)total;
            p += n;
            len -= (size_t)n;
            total += (size_t)n;
        }
    }
    return (ssize_t)total;
}

ssize_t pwritev(int fd, const struct iovec *iov, int iovcnt, off_t offset) {
    size_t total = 0;
    for (int i = 0; i < iovcnt; i++) {
        uint8_t *p = (uint8_t *)iov[i].iov_base;
        size_t len = iov[i].iov_len;
        while (len > 0) {
            ssize_t n = pwrite(fd, p, len, offset + (off_t)total);
            if (n < 0) {
                if (errno == EINTR) continue;
                return total ? (ssize_t)total : -1;
            }
            if (n == 0) return (ssize_t)total;
            p += n;
            len -= (size_t)n;
            total += (size_t)n;
        }
    }
    return (ssize_t)total;
}

int lockf(int fd, int cmd, off_t len) {
    struct flock fl;
    memset(&fl, 0, sizeof fl);
    off_t pos = lseek(fd, 0, SEEK_CUR);
    if (pos == (off_t)-1) return -1;
    fl.l_whence = SEEK_SET;
    fl.l_start = pos;
    fl.l_len = len;

    switch (cmd) {
        case F_LOCK:
        case F_TLOCK:
            fl.l_type = F_WRLCK;
            break;
        case F_ULOCK:
            fl.l_type = F_UNLCK;
            break;
        case F_TEST: {
            struct flock test = fl;
            test.l_type = F_WRLCK;
            if (fcntl(fd, F_GETLK, &test) == -1) return -1;
            return test.l_type == F_UNLCK ? 0 : EACCES;
        }
        default:
            errno = EINVAL;
            return -1;
    }

    int op = (cmd == F_LOCK) ? F_SETLKW : F_SETLK;
    return fcntl(fd, op, &fl) == 0 ? 0 : -1;
}

static int group_lookup(const char *name, gid_t gid, int by_name,
                        struct group *grp, char *buf, size_t buflen,
                        struct group **result) {
    *result = NULL;
    FILE *f = fopen("/etc/group", "r");
    if (!f) return ENOENT;

    char line[2048];
    int found = 0;
    char *match = NULL;
    gid_t match_gid = 0;

    while (fgets(line, sizeof line, f)) {
        line[strcspn(line, "\r\n")] = 0;
        char *tmp = xstrdup(line);
        if (!tmp) continue;
        char *save = NULL;
        char *f1 = strtok_r(tmp, ":", &save);
        char *f2 = strtok_r(NULL, ":", &save);
        char *f3 = strtok_r(NULL, ":", &save);
        char *f4 = strtok_r(NULL, ":", &save);
        if (!f1 || !f2 || !f3) { free(tmp); continue; }
        gid_t g = (gid_t)strtoul(f3, NULL, 10);
        int match_now = by_name ? (strcmp(f1, name) == 0) : (g == gid);
        if (match_now) {
            match = tmp;
            match_gid = g;
            found = 1;
            break;
        }
        free(tmp);
    }
    fclose(f);
    if (!found) return ENOENT;

    /* re-parse the matched line into fields */
    char *tmp = match;
    char *save = NULL;
    char *f1 = strtok_r(tmp, ":", &save);
    char *f2 = strtok_r(NULL, ":", &save);
    char *f3 = strtok_r(NULL, ":", &save);
    char *f4 = strtok_r(NULL, ":", &save);
    if (!f1 || !f2 || !f3) return ENOENT;

    char *members[256];
    int nm = 0;
    if (f4 && f4[0]) {
        char *copy = xstrdup(f4);
        if (!copy) return ENOMEM;
        char *s2 = NULL;
        for (char *t = strtok_r(copy, ",", &s2); t && nm < 256; t = strtok_r(NULL, ",", &s2))
            members[nm++] = t;
        free(copy);
    }

    size_t need = strlen(f1) + 1 + strlen(f2) + 1 + (size_t)(nm + 1) * sizeof(char *);
    for (int i = 0; i < nm; i++) need += strlen(members[i]) + 1;
    if (buflen < need) return ERANGE;

    char *p = buf;
    grp->gr_name = p; strcpy(p, f1); p += strlen(f1) + 1;
    grp->gr_passwd = p; strcpy(p, f2); p += strlen(f2) + 1;
    grp->gr_gid = match_gid;
    grp->gr_mem = (char **)p; p += (size_t)(nm + 1) * sizeof(char *);
    for (int i = 0; i < nm; i++) {
        grp->gr_mem[i] = p;
        strcpy(p, members[i]);
        p += strlen(members[i]) + 1;
    }
    grp->gr_mem[nm] = NULL;
    *result = grp;
    free(tmp);
    return 0;
}

int getgrgid_r(gid_t gid, struct group *grp, char *buf, size_t buflen, struct group **result) {
    return group_lookup(NULL, gid, 0, grp, buf, buflen, result);
}

int getgrnam_r(const char *name, struct group *grp, char *buf, size_t buflen, struct group **result) {
    if (!name) { errno = EINVAL; return -1; }
    return group_lookup(name, (gid_t)-1, 1, grp, buf, buflen, result);
}

static int iface_index(const char *name) {
    int s = socket(AF_INET, SOCK_DGRAM, 0);
    if (s < 0) return 0;
    struct ifreq ifr;
    memset(&ifr, 0, sizeof ifr);
    strncpy(ifr.ifr_name, name, IFNAMSIZ - 1);
    int idx = 0;
    if (ioctl(s, SIOCGIFINDEX, &ifr) == 0) idx = ifr.ifr_ifindex;
    close(s);
    return idx;
}

int getifaddrs(struct ifaddrs **ifap) {
    *ifap = NULL;
    FILE *f = fopen("/proc/net/dev", "r");
    if (!f) return -1;

    char line[1024];
    if (!fgets(line, sizeof line, f)) { fclose(f); return -1; }
    if (!fgets(line, sizeof line, f)) { fclose(f); return -1; }

    struct ifaddrs *head = NULL, **tail = &head;
    int s = socket(AF_INET, SOCK_DGRAM, 0);
    if (s < 0) { fclose(f); return -1; }

    while (fgets(line, sizeof line, f)) {
        char *colon = strchr(line, ':');
        if (!colon) continue;
        *colon = 0;
        char *name = line;
        while (*name == ' ') name++;
        char *end = name + strlen(name);
        while (end > name && (end[-1] == '\n' || end[-1] == '\r' || end[-1] == ' '))
            *--end = 0;
        if (*name == 0) continue;

        unsigned int flags = 0;
        if (s >= 0) {
            struct ifreq flags_req;
            memset(&flags_req, 0, sizeof flags_req);
            strncpy(flags_req.ifr_name, name, IFNAMSIZ - 1);
            if (ioctl(s, SIOCGIFFLAGS, &flags_req) == 0) flags = flags_req.ifr_flags;
        }

        struct ifaddrs *a = calloc(1, sizeof *a);
        if (!a) continue;
        a->ifa_name = xstrdup(name);
        a->ifa_flags = flags;
        a->ifa_next = NULL;

        /* Best-effort IPv4 address/netmask; IPv6 is not populated. */
        struct ifreq addr_req;
        memset(&addr_req, 0, sizeof addr_req);
        strncpy(addr_req.ifr_name, name, IFNAMSIZ - 1);
        if (ioctl(s, SIOCGIFADDR, &addr_req) == 0 && addr_req.ifr_addr.sa_family == AF_INET) {
            struct sockaddr_in *sa = calloc(1, sizeof *sa);
            struct sockaddr_in *mask = calloc(1, sizeof *mask);
            if (sa && mask) {
                memcpy(sa, &addr_req.ifr_addr, sizeof *sa);
                if (ioctl(s, SIOCGIFNETMASK, &addr_req) == 0)
                    memcpy(mask, &addr_req.ifr_addr, sizeof *sa);
                a->ifa_addr = (struct sockaddr *)sa;
                a->ifa_netmask = (struct sockaddr *)mask;
            } else {
                free(sa); free(mask);
            }
        }
        if (a->ifa_addr == NULL) {
            /* keep the entry but with no address; callers must tolerate it */
        }

        *tail = a;
        tail = &a->ifa_next;
    }
    close(s);
    fclose(f);
    *ifap = head;
    return 0;
}

void freeifaddrs(struct ifaddrs *ifa) {
    while (ifa) {
        struct ifaddrs *next = ifa->ifa_next;
        free(ifa->ifa_name);
        free(ifa->ifa_addr);
        free(ifa->ifa_netmask);
        free(ifa->ifa_broadaddr);
        free(ifa);
        ifa = next;
    }
}

struct if_nameindex *if_nameindex(void) {
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list) != 0) return NULL;
    int n = 0;
    for (struct ifaddrs *p = list; p; p = p->ifa_next) n++;
    struct if_nameindex *arr = calloc((size_t)n + 1, sizeof *arr);
    if (!arr) { freeifaddrs(list); return NULL; }
    int i = 0;
    for (struct ifaddrs *p = list; p; p = p->ifa_next) {
        arr[i].if_index = iface_index(p->ifa_name);
        arr[i].if_name = p->ifa_name ? xstrdup(p->ifa_name) : NULL;
        i++;
    }
    freeifaddrs(list);
    return arr;
}

void if_freenameindex(struct if_nameindex *ni) {
    if (!ni) return;
    while (ni->if_name) {
        free(ni->if_name);
        ni++;
    }
    free(ni);
}

FILE *fopen64(const char *path, const char *mode) {
    return fopen(path, mode);
}

int fseeko64(FILE *stream, off_t offset, int whence) {
    return fseeko(stream, offset, whence);
}

off_t ftello64(FILE *stream) {
    return ftello(stream);
}