"""Lightweight failures shared by HTTP scenarios and the Gornilo adapter."""


class Failure(Exception):
    def __init__(self, code, message):
        super().__init__(message)
        self.code = code
        self.message = message

    @staticmethod
    def CORRUPT(message):
        return Failure(102, message)

    @staticmethod
    def MUMBLE(message):
        return Failure(103, message)

    @staticmethod
    def DOWN(message):
        return Failure(104, message)

    @staticmethod
    def CHECKER_ERROR(message):
        return Failure(110, message)
