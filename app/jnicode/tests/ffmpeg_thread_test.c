#include "ffmpeg_thread.h"
#include <assert.h>
#include <errno.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t condition = PTHREAD_COND_INITIALIZER;
static int entered;
static int released;
static int completed;
static int expected_context;

int ffmpeg_exec(int argc, char **argv) {
    assert(argc == 2);
    assert(strcmp(argv[0], "ffmpeg") == 0);
    assert(strcmp(argv[1], "command") == 0);
    assert(ffmpeg_thread_context() == &expected_context);
    pthread_mutex_lock(&lock);
    entered = 1;
    pthread_cond_broadcast(&condition);
    while (!released) pthread_cond_wait(&condition, &lock);
    pthread_mutex_unlock(&lock);
    // Exercise both FFmpeg's exit_program path and ordinary function return.
    if (expected_context % 2 == 0) ffmpeg_thread_exit(7);
    return 7;
}

static void finished(int result, void *context) {
    assert(result == 7);
    assert(context == &expected_context);
    assert(ffmpeg_thread_context() == NULL);
    pthread_mutex_lock(&lock);
    completed++;
    pthread_cond_broadcast(&condition);
    pthread_mutex_unlock(&lock);
}

static char **arguments(void) {
    char **argv = calloc(3, sizeof(*argv));
    argv[0] = strdup("ffmpeg");
    argv[1] = strdup("command");
    return argv;
}

int main(void) {
    for (int i = 0; i < 500; ++i) {
        expected_context = i;
        entered = released = 0;
        assert(ffmpeg_thread_run_cmd(2, arguments(), finished, &expected_context) == 0);
        pthread_mutex_lock(&lock);
        while (!entered) pthread_cond_wait(&condition, &lock);
        pthread_mutex_unlock(&lock);
        char **rejected = arguments();
        assert(ffmpeg_thread_run_cmd(2, rejected, finished, NULL) == EBUSY);
        // On rejection ownership remains with the caller.
        free(rejected[0]); free(rejected[1]); free(rejected);
        pthread_mutex_lock(&lock);
        released = 1;
        pthread_cond_broadcast(&condition);
        while (completed <= i) pthread_cond_wait(&condition, &lock);
        pthread_mutex_unlock(&lock);
    }
    printf("PASS: 500 native tasks; concurrent rejection, callbacks, TLS and cleanup\n");
    return 0;
}
