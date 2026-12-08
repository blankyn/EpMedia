#include "ffmpeg_thread.h"
#include <pthread.h>
#include <stdlib.h>
#include <errno.h>

int ffmpeg_exec(int argc, char **argv);

typedef struct {
    int argc;
    char **argv;
    void (*callback)(int, void *);
    void *context;
} Command;

static pthread_mutex_t command_lock = PTHREAD_MUTEX_INITIALIZER;
static int running;
static pthread_key_t command_key;
static pthread_once_t key_once = PTHREAD_ONCE_INIT;
static int key_error;

static void create_key(void) {
    key_error = pthread_key_create(&command_key, NULL);
}

void *ffmpeg_thread_context(void) {
    pthread_once(&key_once, create_key);
    if (key_error) return NULL;
    Command *command = pthread_getspecific(command_key);
    return command ? command->context : NULL;
}

void ffmpeg_thread_exit(int result) {
    Command *command = pthread_getspecific(command_key);
    if (command) {
        void (*callback)(int, void *) = command->callback;
        void *context = command->context;
        for (int i = 0; i < command->argc; ++i) free(command->argv[i]);
        free(command->argv);
        free(command);
        pthread_setspecific(command_key, NULL);
        /* FFmpeg cleanup has finished before exit_program reaches this point. */
        pthread_mutex_lock(&command_lock);
        running = 0;
        pthread_mutex_unlock(&command_lock);
        if (callback) callback(result, context);
    }
    pthread_exit(NULL);
}

static void *run_command(void *argument) {
    Command *command = argument;
    if (pthread_setspecific(command_key, command) != 0) {
        /* Still release ownership and report failure if TLS allocation fails. */
        void (*callback)(int, void *) = command->callback;
        void *context = command->context;
        for (int i = 0; i < command->argc; ++i) free(command->argv[i]);
        free(command->argv);
        free(command);
        pthread_mutex_lock(&command_lock);
        running = 0;
        pthread_mutex_unlock(&command_lock);
        if (callback) callback(-1, context);
        return NULL;
    }
    int result = ffmpeg_exec(command->argc, command->argv);
    ffmpeg_thread_exit(result);
    return NULL;
}

int ffmpeg_thread_run_cmd(int argc, char **argv,
        void (*callback)(int, void *), void *context) {
    pthread_once(&key_once, create_key);
    if (key_error) return key_error;
    Command *command = malloc(sizeof(*command));
    if (!command) return ENOMEM;
    command->argc = argc;
    command->argv = argv;
    command->callback = callback;
    command->context = context;
    pthread_mutex_lock(&command_lock);
    if (running) {
        pthread_mutex_unlock(&command_lock);
        free(command);
        return EBUSY;
    }
    running = 1;
    pthread_mutex_unlock(&command_lock);

    pthread_attr_t attributes;
    int result = pthread_attr_init(&attributes);
    if (result == 0) {
        result = pthread_attr_setdetachstate(&attributes, PTHREAD_CREATE_DETACHED);
        if (result == 0) {
            pthread_t thread;
            result = pthread_create(&thread, &attributes, run_command, command);
        }
        pthread_attr_destroy(&attributes);
    }
    if (result != 0) {
        pthread_mutex_lock(&command_lock);
        running = 0;
        pthread_mutex_unlock(&command_lock);
        free(command);
    }
    return result;
}

int ffmpeg_thread_cancel(void) {
    return -1;
}
