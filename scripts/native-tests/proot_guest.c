/* Linux guest regression probe for Agora's Android PRoot runner.
 * In an isolated Ubuntu guest: cc -O2 -Wall -Wextra -pthread proot_guest.c -o probe -lrt
 * ./probe signals && ./probe reopen && ./probe shm
 * Run each test separately to report independent failures with an old runner.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/wait.h>
#include <unistd.h>

#define CHECK(test) do { if (!(test)) { \
    fprintf(stderr, "line %d: %s failed (errno %d)\n", __LINE__, #test, errno); \
    exit(1); \
} } while (0)

static volatile sig_atomic_t delivered;
static void receive(int sig) { delivered = sig; }

static void *worker(void *arg) {
    sigset_t current;
    CHECK(pthread_sigmask(SIG_SETMASK, NULL, &current) == 0);
    CHECK(sigismember(&current, SIGUSR1) == 1);
    return arg;
}

static void signals(void) {
    struct sigaction action = {.sa_handler = receive};
    sigset_t all, single, previous, current;
    sigemptyset(&action.sa_mask);
    sigfillset(&all);

    /* No handler: keep even broad masks intact. */
    CHECK(pthread_sigmask(SIG_BLOCK, &all, &previous) == 0);
    CHECK(pthread_sigmask(SIG_SETMASK, &previous, &current) == 0);
    CHECK(sigismember(&current, SIGSYS) == 1);

    CHECK(sigaction(SIGSYS, &action, NULL) == 0);
    sigemptyset(&single);
    sigaddset(&single, SIGSYS);
    CHECK(pthread_sigmask(SIG_BLOCK, &single, NULL) == 0);
    CHECK(raise(SIGSYS) == 0 && delivered == 0);
    CHECK(pthread_sigmask(SIG_UNBLOCK, &single, NULL) == 0);
    CHECK(delivered == SIGSYS);
    delivered = 0;

    /* glibc temporarily blocks signals around clone. A blocked Android
     * trap in the new thread must not remove the process-wide handler. */
    sigemptyset(&single);
    sigaddset(&single, SIGUSR1);
    CHECK(pthread_sigmask(SIG_BLOCK, &single, NULL) == 0);
    for (int i = 0; i < 64; i++) {
        pthread_t tid;
        void *ret = NULL;
        CHECK(pthread_create(&tid, NULL, worker, &i) == 0);
        CHECK(pthread_join(tid, &ret) == 0 && ret == &i);
    }
    CHECK(sigaction(SIGSYS, NULL, &action) == 0 && action.sa_handler == receive);
    CHECK(raise(SIGSYS) == 0 && delivered == SIGSYS);
}

static void reopen(void) {
    char path[64], bytes[5] = {0};
    int original = memfd_create("agora-probe", MFD_CLOEXEC);
    CHECK(original >= 0);
    CHECK(write(original, "test", 4) == 4);
    snprintf(path, sizeof(path), "/proc/self/fd/%d", original);
    int reader = open(path, O_RDONLY | O_CLOEXEC);
    CHECK(reader >= 0);
    int flags = fcntl(reader, F_GETFL);
    CHECK(flags >= 0 && (flags & O_ACCMODE) == O_RDONLY);
    CHECK(fcntl(reader, F_GETFD) == FD_CLOEXEC);
    CHECK(write(reader, "x", 1) == -1 && errno == EBADF);
    CHECK(read(reader, bytes, 4) == 4 && !strcmp(bytes, "test"));
    CHECK(lseek(original, 0, SEEK_CUR) == 4);
    CHECK(close(reader) == 0 && close(original) == 0);
    int pipefd[2];
    CHECK(pipe(pipefd) == 0);
    snprintf(path, sizeof(path), "/proc/self/fd/%d", pipefd[1]);
    int stream = open(path, O_WRONLY);
    CHECK(stream >= 0 && write(stream, "p", 1) == 1);
    CHECK(read(pipefd[0], bytes, 1) == 1 && bytes[0] == 'p');
    CHECK(close(stream) == 0 && close(pipefd[0]) == 0 && close(pipefd[1]) == 0);
}

static void shared_memory(void) {
    char name[64];
    snprintf(name, sizeof(name), "/agora-probe-%ld", (long)getpid());
    int fd = shm_open(name, O_RDWR | O_CREAT | O_EXCL, 0600);
    CHECK(fd >= 0);
    int other = shm_open(name, O_RDWR, 0);
    CHECK(shm_unlink(name) == 0 && other >= 0);
    CHECK(ftruncate(fd, 4096) == 0);
    int *p = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    CHECK(p != MAP_FAILED);
    *p = 19;
    pid_t child = fork();
    CHECK(child >= 0);
    if (child == 0) {
        int *q = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, other, 0);
        if (q == MAP_FAILED || *q != 19) _exit(2);
        *q = 42;
        _exit(0);
    }
    int status;
    CHECK(waitpid(child, &status, 0) == child);
    CHECK(WIFEXITED(status) && WEXITSTATUS(status) == 0 && *p == 42);
    CHECK(munmap(p, 4096) == 0 && close(fd) == 0 && close(other) == 0);
}

int main(int argc, char **argv) {
    if (argc != 2) return 2;
    if (!strcmp(argv[1], "signals")) signals();
    else if (!strcmp(argv[1], "reopen")) reopen();
    else if (!strcmp(argv[1], "shm")) shared_memory();
    else return 2;
    printf("PASS %s\n", argv[1]);
    return 0;
}
