typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;
typedef unsigned long u64;

#define AF_NETLINK 16
#define SOCK_RAW 3
#define NETLINK_GENERIC 16
#define NLM_F_REQUEST 1
#define NLM_F_ACK 4
#define NLMSG_ERROR 2
#define GENL_ID_CTRL 16
#define CTRL_CMD_GETFAMILY 3
#define CTRL_ATTR_FAMILY_ID 1
#define CTRL_ATTR_FAMILY_NAME 2
#define NL80211_CMD_VENDOR 103
#define NL80211_ATTR_IFINDEX 3
#define NL80211_ATTR_VENDOR_ID 195
#define NL80211_ATTR_VENDOR_SUBCMD 196
#define NL80211_ATTR_VENDOR_DATA 197
#define QCA_VENDOR_ID 0x001374

struct sockaddr_nl { u16 nl_family; u16 nl_pad; u32 nl_pid; u32 nl_groups; };
struct nlmsghdr { u32 nlmsg_len; u16 nlmsg_type; u16 nlmsg_flags; u32 nlmsg_seq; u32 nlmsg_pid; };
struct genlmsghdr { u8 cmd; u8 version; u16 reserved; };
struct nlattr { u16 nla_len; u16 nla_type; };

static long sc6(long n, long a, long b, long c, long d, long e, long f) {
    register long x0 asm("x0") = a;
    register long x1 asm("x1") = b;
    register long x2 asm("x2") = c;
    register long x3 asm("x3") = d;
    register long x4 asm("x4") = e;
    register long x5 asm("x5") = f;
    register long x8 asm("x8") = n;
    asm volatile("svc #0" : "+r"(x0)
                 : "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5), "r"(x8)
                 : "memory");
    return x0;
}
static long sys_socket(long dom, long type, long proto) { return sc6(198, dom, type, proto, 0, 0, 0); }
static long sys_bind(long fd, void *addr, long len) { return sc6(200, fd, (long)addr, len, 0, 0, 0); }
static long sys_sendto(long fd, void *buf, long len, long flags, void *addr, long alen) { return sc6(206, fd, (long)buf, len, flags, (long)addr, alen); }
static long sys_recvfrom(long fd, void *buf, long len, long flags, void *addr, void *alen) { return sc6(207, fd, (long)buf, len, flags, (long)addr, (long)alen); }
static long sys_close(long fd) { return sc6(57, fd, 0, 0, 0, 0, 0); }
static long sys_getpid(void) { return sc6(172, 0, 0, 0, 0, 0, 0); }
static long sys_write(long fd, void *buf, long len) { return sc6(64, fd, (long)buf, len, 0, 0, 0); }

static void *xmemcpy(void *d, const void *s, long n) {
    u8 *dd = (u8 *)d; const u8 *ss = (const u8 *)s;
    while (n--) *dd++ = *ss++;
    return d;
}
static void *xmemset(void *d, int c, long n) {
    u8 *dd = (u8 *)d;
    while (n--) *dd++ = (u8)c;
    return d;
}
static int xstrlen(const char *s) { int n = 0; while (s[n]) n++; return n; }
static void string_out(const char *s) { sys_write(1, (void *)s, xstrlen(s)); }
static void num_out(const char *prefix, long v) {
    char b[64]; int i = 0; int n = 0;
    while (prefix[n]) b[n] = prefix[n], n++;
    char t[24]; int j = 0;
    if (v < 0) { b[n++] = '-'; v = -v; }
    if (v == 0) t[j++] = '0';
    while (v > 0) { t[j++] = '0' + (v % 10); v /= 10; }
    while (j > 0) b[n++] = t[--j];
    b[n++] = '\n';
    sys_write(1, b, n);
    (void)i;
}
static int align4(int x) { return (x + 3) & ~3; }

static int add_attr(u8 *buf, int *len, u16 type, const void *data, int dlen) {
    int total = 4 + dlen;
    int padded = align4(total);
    struct nlattr *a = (struct nlattr *)(buf + *len);
    a->nla_len = (u16)total;
    a->nla_type = type;
    if (dlen) xmemcpy(buf + *len + 4, data, dlen);
    if (padded > total) xmemset(buf + *len + total, 0, padded - total);
    *len += padded;
    return 0;
}

static int parse_int(const char *s) {
    int v = 0;
    while (*s >= '0' && *s <= '9') { v = v * 10 + (*s - '0'); s++; }
    return v;
}

static int send_msg(int fd, u32 pid, struct sockaddr_nl *kern, void *buf, int len) {
    struct nlmsghdr *nh = (struct nlmsghdr *)buf;
    nh->nlmsg_len = (u32)len;
    nh->nlmsg_pid = pid;
    return (int)sys_sendto(fd, buf, len, 0, kern, sizeof(*kern));
}

int c_main(int argc, char **argv) {
    if (argc < 4 || argc > 5) { string_out("usage: nlvendor <ifindex> <subcmd> <attr:val[:4]>...\n"); return 2; }
    int ifindex = parse_int(argv[1]);
    int subcmd = parse_int(argv[2]);
    int fd = (int)sys_socket(AF_NETLINK, SOCK_RAW, NETLINK_GENERIC);
    if (fd < 0) { num_out("socket err=", -fd); return 1; }
    struct sockaddr_nl local; xmemset(&local, 0, sizeof(local));
    local.nl_family = AF_NETLINK;
    local.nl_pid = (u32)sys_getpid();
    if (sys_bind(fd, &local, sizeof(local)) < 0) { string_out("bind failed\n"); return 1; }
    struct sockaddr_nl kern; xmemset(&kern, 0, sizeof(kern));
    kern.nl_family = AF_NETLINK;

    u8 buf[4096]; u8 rbuf[4096];
    /* resolve nl80211 family id */
    xmemset(buf, 0, sizeof(buf));
    struct nlmsghdr *nh = (struct nlmsghdr *)buf;
    nh->nlmsg_type = GENL_ID_CTRL;
    nh->nlmsg_flags = NLM_F_REQUEST;
    nh->nlmsg_seq = 1;
    int off = (int)sizeof(struct nlmsghdr);
    struct genlmsghdr *gh = (struct genlmsghdr *)(buf + off);
    gh->cmd = CTRL_CMD_GETFAMILY;
    gh->version = 1;
    off += 4;
    add_attr(buf, &off, CTRL_ATTR_FAMILY_NAME, "nl80211", 8);
    if (send_msg(fd, local.nl_pid, &kern, buf, off) < 0) { string_out("send family failed\n"); return 1; }
    long n = sys_recvfrom(fd, rbuf, sizeof(rbuf), 0, 0, 0);
    if (n < 20) { num_out("recv family err=", n); return 1; }
    int fam = -1;
    struct nlmsghdr *rh = (struct nlmsghdr *)rbuf;
    if (rh->nlmsg_type == NLMSG_ERROR) { num_out("family NLMSG_ERROR=", *(int *)(rbuf + sizeof(struct nlmsghdr))); return 1; }
    int aoff = (int)sizeof(struct nlmsghdr) + 4;
    while (aoff + 4 <= n && aoff + 4 <= (int)rh->nlmsg_len) {
        struct nlattr *a = (struct nlattr *)(rbuf + aoff);
        if (a->nla_len < 4 || aoff + a->nla_len > n) break;
        if (a->nla_len >= 6 && (a->nla_type & 0x3fff) == CTRL_ATTR_FAMILY_ID) {
            fam = *(u16 *)(rbuf + aoff + 4);
        }
        aoff += align4(a->nla_len);
    }
    if (fam < 0) { string_out("nl80211 family not found\n"); return 1; }
    num_out("nl80211 family=", fam);

    /* build vendor data: QCA attrs */
    u8 vdata[1024]; int vlen = 0;
    for (int i = 3; i < argc; i++) {
        char *s = argv[i];
        int aid = 0, val = 0, wide = 0;
        while (*s >= '0' && *s <= '9') { aid = aid * 10 + (*s - '0'); s++; }
        if (*s == ':') s++;
        while (*s >= '0' && *s <= '9') { val = val * 10 + (*s - '0'); s++; }
        if (*s == ':' && s[1] == '4') wide = 1;
        if (wide) {
            u32 w = (u32)val;
            add_attr(vdata, &vlen, (u16)aid, &w, 4);
        } else {
            u8 b = (u8)val;
            add_attr(vdata, &vlen, (u16)aid, &b, 1);
        }
    }
    xmemset(buf, 0, sizeof(buf));
    nh = (struct nlmsghdr *)buf;
    nh->nlmsg_type = (u16)fam;
    nh->nlmsg_flags = NLM_F_REQUEST | NLM_F_ACK;
    nh->nlmsg_seq = 2;
    off = (int)sizeof(struct nlmsghdr);
    gh = (struct genlmsghdr *)(buf + off);
    gh->cmd = NL80211_CMD_VENDOR;
    gh->version = 0;
    off += 4;
    u32 v = (u32)ifindex; add_attr(buf, &off, NL80211_ATTR_IFINDEX, &v, 4);
    v = QCA_VENDOR_ID; add_attr(buf, &off, NL80211_ATTR_VENDOR_ID, &v, 4);
    v = (u32)subcmd; add_attr(buf, &off, NL80211_ATTR_VENDOR_SUBCMD, &v, 4);
    add_attr(buf, &off, NL80211_ATTR_VENDOR_DATA | 0x8000, vdata, vlen);
    if (send_msg(fd, local.nl_pid, &kern, buf, off) < 0) { string_out("send vendor failed\n"); return 1; }
    n = sys_recvfrom(fd, rbuf, sizeof(rbuf), 0, 0, 0);
    if (n < 20) { num_out("recv vendor err=", n); return 1; }
    rh = (struct nlmsghdr *)rbuf;
    if (rh->nlmsg_type == NLMSG_ERROR) {
        int err = *(int *)(rbuf + sizeof(struct nlmsghdr));
        num_out("vendor ack err=", err);
        sys_close(fd);
        return err ? 1 : 0;
    }
    num_out("vendor reply type=", rh->nlmsg_type);
    sys_close(fd);
    return 0;
}

void cstart(unsigned long *sp) {
    int argc = (int)sp[0];
    char **argv = (char **)(sp + 1);
    int rc = c_main(argc, argv);
    sc6(93, rc, 0, 0, 0, 0, 0);
}

__asm__(".global _start\n_start:\n mov x0, sp\n bl cstart\n");
